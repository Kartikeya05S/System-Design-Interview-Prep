# Distributed Rate Limiter

A rate limiter sits in front of an API and decides whether each request gets
through. It's a small service with outsized leverage: it protects every other
system behind it, and it's a model problem for almost every distributed-systems
trade-off. This chapter starts from the in-process limiter in the companion
repo and ends with one that scales to a global cluster.

## Step 1 — Scope and back-of-envelope

### Functional requirements

- Decide **allowed / rejected** for each request, given a (client, route) pair.
- Support multiple algorithms behind one interface (fixed window, sliding
  window, token bucket).
- Configure limits per (client, route) — different APIs get different budgets.
- Communicate back to the client: a `429` response with `Retry-After`.

### Non-functional requirements

- **Throughput.** Adds at most a few hundred microseconds per request.
- **Availability.** Higher than every service it protects. If the rate limiter
  is down, the platform is down.
- **Scale.** Horizontal — one box must not be the limit.
- **Consistency.** Mild over-shoot is acceptable during failures. Hard under-
  shoot (rejecting good traffic) is not.

### Back-of-envelope

- Suppose the API serves **100K req/s** at peak, across **10K active clients**.
- One rate-limit check ≈ a few Redis ops. Redis on commodity hardware does
  ~100K ops/s per node. **At least 5 Redis nodes** for headroom.
- State per client per route ≈ 60 B. 10K × 50 routes × 60 B ≈ **30 MB total** —
  fits comfortably in memory.

The whole problem is bound by latency, not data. We're optimizing for tiny,
ultra-frequent decisions.

## Step 2 — High-level design

<pre class="diagram">
                          ┌──────────────────┐
   client ──── HTTP ───▶  │   API Gateway    │
                          └────────┬─────────┘
                                   │ allowRequest(client, route)
                                   ▼
                          ┌──────────────────┐
                          │  Rate Limiter    │
                          │  (stateless lib  │
                          │   or sidecar)    │
                          └────────┬─────────┘
                                   │ Lua script (atomic)
                                   ▼
                          ┌──────────────────┐
                          │  Redis Cluster   │  (sharded by client_id)
                          └──────────────────┘

         on allow → forward to backend       on reject → 429 + Retry-After
</pre>

The rate limiter is a **library** linked into the gateway or a **sidecar**
running next to it. Either way it's stateless; all the state lives in Redis.

### API contract

The internal contract is one method; the external HTTP contract is one header:

```text
allowRequest(clientId, route) -> AllowResult { allowed, remaining, resetAfterMs }

# When allowed   : forward; add X-RateLimit-Remaining: N
# When rejected  : HTTP 429 + Retry-After: <seconds>
```

### Data model

Three keys per (client, route), depending on algorithm:

```text
fixed_window     : count:{client}:{route}:{windowStart} -> int (TTL = window)
sliding_log      : log:{client}:{route}                 -> sorted set of timestamps
token_bucket     : tb:{client}:{route}                  -> hash {tokens, lastRefill}
```

Configuration lives in a separate, mostly-cold store:

```text
limit_config (client, route) -> { algorithm, capacity, refillRate, window }
```

## Step 3 — Deep dive

### 3a — The three algorithms (and which to pick)

This is the question interviewers always probe. The repo's
`RateLimitingStrategy` has all three.

**Fixed window.** Count requests per fixed window (e.g. each minute). Cheapest;
allows up to 2× the limit at the boundary (99 reqs at second 59, 100 more at
second 00).

```text
key = count:{client}:{route}:{floor(now / window) * window}
INCR key
EXPIRE key window     (idempotent, runs first time)
return value <= limit
```

**Sliding window log.** Store the timestamp of each request; count how many fall
in the trailing window. Exact. Memory O(requests) per (client, route) — too big
if you allow many requests per window. In the repo we replaced
`CopyOnWriteArrayList` with a plain `ArrayDeque` and guard it with
`synchronized`; in Redis the equivalent is a sorted set + ZRANGEBYSCORE.

**Token bucket.** A bucket holds up to `capacity` tokens. Tokens refill at rate
`R/sec`. Each request takes one; if empty, reject. Allows controlled bursts up
to capacity. The standard production answer.

| Algorithm | Memory | Burst behavior | Boundary accuracy | Default? |
|---|---|---|---|---|
| Fixed window | O(1) | Allows 2× at edges | Low | Only if you don't care |
| Sliding window log | O(R) per key | Exact | High | Niche |
| Sliding window counter | O(1) per key | Smooth | Medium | Good fallback |
| Token bucket | O(1) per key | Smooth, allows bursts | High | ★ Default |

### 3b — Why it must be atomic, and how to make it so

The single most common interview pitfall is a check-then-act race:

```text
n = GET key            ◀── thread A and B both read n=99
if n < 100:
    INCR key           ◀── both increment; final value = 101
```

Two requests both pass even though the limit was supposed to be 100. The
**read-modify-write must be atomic**. Three ways to fix it, ranked by quality:

1. **Lua script in Redis.** Redis runs scripts atomically per-shard. This is
   the standard answer. One round trip; no race.

   ```lua
   -- KEYS[1] = bucket key, ARGV = {capacity, refillRate, now}
   local b = redis.call('HMGET', KEYS[1], 'tokens', 'last')
   local tokens = tonumber(b[1]) or tonumber(ARGV[1])
   local last   = tonumber(b[2]) or tonumber(ARGV[3])
   local delta  = (tonumber(ARGV[3]) - last) * tonumber(ARGV[2])
   tokens = math.min(tokens + delta, tonumber(ARGV[1]))
   if tokens >= 1 then
       tokens = tokens - 1
       redis.call('HMSET', KEYS[1], 'tokens', tokens, 'last', ARGV[3])
       return 1
   else
       redis.call('HMSET', KEYS[1], 'tokens', tokens, 'last', ARGV[3])
       return 0
   end
   ```

2. **`INCR` with TTL on first write.** Works for fixed-window. Single atomic
   command; no script needed.

3. **WATCH/MULTI/EXEC.** Optimistic; retries on contention. Workable but more
   round trips than option 1.

This is the same lesson as the repo's `TokenBucketRateLimiter` — the in-process
version used method-level `synchronized` to make check-and-decrement atomic.
The distributed version uses a Lua script for the same reason.

### 3c — Sharding the rate-limiter state

Hash by `clientId`. Two consequences:

- **All keys for a single client land on one Redis shard.** Atomic ops "just
  work" — the Lua script is local to the shard.
- **Hot tenants concentrate load.** If one client is 10× louder than the
  average, one shard runs hot. Mitigation: a *secondary* key per (client, hour)
  to detect runaway tenants and apply a stricter per-shard limit on them.

### 3d — What happens when Redis fails

Two failure modes worth naming aloud:

| Failure | What it looks like | Mitigation |
|---|---|---|
| **Redis partition / down** | Limiter can't read its state | **Fail open** for low-stakes APIs; **fail closed** for money-paths. Use a **per-process token bucket** as a local fallback so the system degrades to a coarse limit instead of "all or nothing." |
| **Hot key** | One client saturates one shard | Local in-process cache of recent decisions; or split a logical key into N physical keys (`tb:{client}:{route}:{rand(N)}`) and divide capacity. |
| **Cold start** | New limiter instance has no local state | The local fallback bucket starts full — accept a brief over-allowance during warm-up. |

### 3e — Returning useful information to the client

Headers turn a rate limiter from a blunt 429-emitter into a polite collaborator:

```text
X-RateLimit-Limit:     1000
X-RateLimit-Remaining: 37
X-RateLimit-Reset:     1700000000          (unix seconds)
Retry-After:           12                  (seconds; on 429)
```

Most well-built clients respect `Retry-After`; clients that don't, you can
escalate against (longer back-offs on repeat offenders).

### 3f — Multi-region rate limiting

If you have services in 3 regions and one global limit, you have a choice:

- **Strict global.** Send every decision to one region's Redis. Adds cross-
  region latency to every request. Almost never worth it.
- **Per-region quotas with eventual reconciliation.** Each region gets a share
  of the global limit (e.g. 1/3 each). Mild overshoot during traffic skews is
  acceptable.
- **CRDT counters** (e.g. PN-Counter). Counts converge across regions; lets you
  share state without strict serialization. Best when "approximately right" is
  fine.

Most production systems land on **per-region quotas**.

## Step 4 — Wrap up

### Bottleneck at 10× scale

At a million req/s the gateway hop *to* Redis becomes the cost. Two responses:

1. **Local "leaky" caches.** Each limiter caches a small per-client allowance
   it can spend without hitting Redis; refills periodically.
2. **Co-locate.** Run Redis on every gateway host as a replica; writes still
   serialize through the primary, but reads avoid the network.

### Failure-mode review

- Redis down → local fallback bucket → "approximate" limit, never zero protect.
- Hot key → split logical key + local cache.
- Misconfigured limits → safe-defaults config; staged rollout for changes.

### What's out of scope

- **Application-level fairness** (weighted fair queuing across tenants). A real
  product likely wants this; we'd build it on top of basic rate limiting.
- **Reputation / abuse scoring.** Different problem; usually a separate service
  that *feeds* tightened limits into this one.

### Trade-off summary

| Choice | Take | Pay |
|---|---|---|
| Token bucket | Smooth bursts, simple math | Slightly more complex than fixed window |
| Redis + Lua | Atomic, fast, easy | Adds Redis as a dependency in the critical path |
| Per-region quotas | Cheap, multi-region | Mild global over-allowance |
| Fail-open default | High availability | Brief over-allow during outages |

<div class="revision" markdown="1">

**Revision card — Distributed Rate Limiter**

- **Default algorithm:** **token bucket**. O(1) memory; smooth bursts.
- **Atomic check-and-update** via Redis **Lua script** (one round trip).
- **Shard by `clientId`** so each client's state stays on one Redis shard.
- **Fail open** for low-stakes APIs with a **local fallback bucket**; never
  let the limiter take the system down.
- **Multi-region:** per-region quota; accept mild overshoot.
- **Always send `Retry-After` and `X-RateLimit-*` headers.**

</div>
