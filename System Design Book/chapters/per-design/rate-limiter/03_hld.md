# Part III — High-Level Design

The LLD assumed one process. Production assumes hundreds of API
gateways across regions, all needing to share the same counters
*and* maintain sub-ms latency. The trick is choosing where state
lives, who reads it atomically, and how to fail gracefully when any
of it breaks.

We follow **Alex Xu's four steps**.

## Chapter 13 — Step 1 recap

From Part I:

- ~**100,000 req/s** at peak across **10,000 clients × 50 routes**.
- **State is tiny** — ~80 MB total.
- Latency budget < **1 ms p99** added by the limiter.
- **HA mandatory** — limiter outage = API outage.
- Per-region acceptable; mild global overshoot is OK.

The dominant qualities: **HA, low-latency, atomic-per-shard,
approximate-global**.

## Chapter 14 — Step 2: propose the high-level design

Three artifacts as usual: a diagram, an API contract, a data model.

### 14.1 Architecture

<pre class="diagram">
                  ┌──────────────────────────┐
   client ─HTTP─▶ │   API gateway (Envoy)    │
                  │   + Rate-limit sidecar    │
                  │   (or library in process) │
                  └─────────┬────────────────┘
                            │ allow?(client, route)
                            ▼
                  ┌──────────────────────────┐
                  │  Local rate-limit cache  │   per-instance L1
                  │  (10ms TTL on decisions  │   (absorbs duplicate
                  │   for hot users)         │    sub-second checks)
                  └─────────┬────────────────┘
                            │ on miss / write
                            ▼
                  ┌──────────────────────────┐
                  │  Redis cluster (sharded  │   single source of
                  │  by clientId hash)        │   truth for counters
                  │                           │
                  │  Each shard runs the      │
                  │  atomic Lua script        │
                  └──────────────────────────┘
                            │
                            ▼
                  ┌──────────────────────────┐
                  │  Config service           │  limit configs;
                  │  (limits per tenant/route)│  long-cached in
                  │                           │  the sidecar
                  └──────────────────────────┘
</pre>

**Reading the diagram, top to bottom.** Five layers, each absorbing
a different failure mode:

1. **API gateway with rate-limit sidecar.** Envoy or NGINX terminates
   the HTTP connection; a sidecar (or in-process library) is the
   rate-limit decision point. Every request hits it; allowed
   requests continue, rejected ones get 429 here without ever
   touching the backend.
2. **Local L1 cache.** A few hundred entries per gateway, keyed by
   `(clientId, route)`. Holds the **most recent decision** for ~10
   ms. Absorbs duplicate sub-second hits — important for very
   bursty clients (a webpage firing 20 requests within 200 ms).
3. **Redis cluster.** The **source of truth** for counters. Sharded
   by `hash(clientId)` so each client's state lives entirely on
   one shard — that's what makes the atomic Lua script possible.
4. **Atomic Lua script.** Each shard runs a single short Lua script
   that reads the bucket, refills, checks, decrements, returns the
   decision — all in one round trip, atomically on the shard.
5. **Config service.** Limits change weekly, not per request.
   The sidecar caches limit configs for minutes; refreshes
   asynchronously.

The data plane (the request path) **never touches the config service**
on the critical path. The config is in process.

### 14.2 API contract

The limiter is **internal**; clients don't talk to it directly. The
gateway calls it as a library / sidecar:

```text
allowRequest(clientId, route)
  → AllowResult {
        allowed:       bool,
        remaining:     int,
        retryAfterMs:  int (only on rejected),
        algorithm:     enum,
        windowStart:   long,
        windowEnd:     long
    }
```

The **external HTTP contract** when a request is rejected:

```http
HTTP/1.1 429 Too Many Requests
Retry-After: 12                       (seconds until next allowed)
X-RateLimit-Limit: 1000              (configured limit)
X-RateLimit-Remaining: 0             (always 0 on a 429)
X-RateLimit-Reset: 1700000000        (unix seconds when the window resets)
Content-Type: application/json

{
  "error": "Rate limit exceeded",
  "limit": 1000,
  "retryAfter": 12,
  "documentationUrl": "https://docs.example.com/rate-limits"
}
```

On **allowed** requests, helpful headers (so good clients can pace
themselves):

```http
X-RateLimit-Limit: 1000
X-RateLimit-Remaining: 37
X-RateLimit-Reset: 1700000000
```

Three production-grade rules in this contract:

- **`Retry-After` is in seconds**, per RFC 7231. Some servers
  emit milliseconds — wrong; ignore them.
- **Headers on every response**, not just rejections. Polite clients
  use the `X-RateLimit-Remaining` to back off voluntarily.
- **Document the rate limits.** Stripe, GitHub, AWS all publish
  exact per-tier limits. Hidden limits frustrate developers and
  trigger angry tweets.

### 14.3 Data model

Three keys per (client, route), depending on algorithm:

```text
fixed_window:
  key:  fw:{client}:{route}:{floor(now / window)}
  val:  INT (count)
  ttl:  windowDuration + small slack

sliding_log:
  key:  sl:{client}:{route}
  val:  ZSET (sorted set of timestamps)
  members aged out by window

token_bucket:
  key:  tb:{client}:{route}
  val:  HASH { tokens, last_refill }
  ttl:  windowDuration × 2

idempotency cache (per gateway):
  key:  decision:{client}:{route}
  val:  recent AllowResult (in memory, ttl 10 ms)
```

**Config** lives in a separate Postgres / Etcd:

```text
limits (tenant_id, route, algorithm, capacity, refill_rate, window_ms)
```

The sidecar polls config every 30 s. On miss, defaults apply.

## Chapter 15 — Step 3: Deep dive — atomic counters in Redis

The single most important piece of the HLD. Get this wrong and the
whole system has the same race we just fixed in the LLD.

### 15.1 The Lua script

Redis runs Lua scripts **atomically per shard**. While a script
runs, nothing else on that shard executes. This is the network-
distributed equivalent of `synchronized`:

```lua
-- KEYS[1] = bucket key
-- ARGV    = { capacity, refillRatePerMs, now, requestCost }
local bucket = redis.call('HMGET', KEYS[1], 'tokens', 'last_refill')
local capacity = tonumber(ARGV[1])
local rate     = tonumber(ARGV[2])
local now      = tonumber(ARGV[3])
local cost     = tonumber(ARGV[4])

local tokens     = tonumber(bucket[1]) or capacity
local lastRefill = tonumber(bucket[2]) or now

local delta = (now - lastRefill) * rate
tokens = math.min(tokens + delta, capacity)

local allowed = 0
if tokens >= cost then
    tokens = tokens - cost
    allowed = 1
end

redis.call('HMSET', KEYS[1],
    'tokens', tokens,
    'last_refill', now)
redis.call('PEXPIRE', KEYS[1], 10 * 60 * 1000)

return { allowed,
         math.floor(tokens),
         math.ceil((capacity - tokens) / rate) }   -- ms until refill
```

**Reading the script, in order:**

1. `HMGET` reads the bucket's two fields. New bucket → both nil; we
   fall back to `capacity` and `now`.
2. **Refill**. `(now - lastRefill) × rate` tokens accrue; cap at
   capacity.
3. **Check**. If `tokens ≥ cost`, allow and deduct; else reject.
4. **Persist**. `HMSET` writes the new state; `PEXPIRE` sets a TTL
   so idle buckets disappear (Redis isn't a free landfill).
5. **Return**. `{allowed (0/1), remaining_tokens, ms_to_full_refill}`.

The **entire script runs atomically**. Two concurrent calls on the
same bucket are serialized by Redis itself. No race possible.

### 15.2 The sidecar code path

```python
def allow(client_id, route):
    # 1. Try L1 cache (in-process)
    cached = l1.get((client_id, route))
    if cached and cached.expires_at > now():
        return cached.result

    # 2. Run the Lua script on the bucket's shard
    config = config_cache.get(client_id, route)
    key = f"tb:{client_id}:{route}"
    res = redis.evalsha(SCRIPT_SHA, 1, key,
                        config.capacity, config.rate, now_ms(), 1)
    allowed, remaining, retry_ms = res

    # 3. Cache the decision briefly
    l1.set((client_id, route), AllowResult(allowed, remaining, retry_ms),
           ttl_ms=10)

    return AllowResult(allowed, remaining, retry_ms)
```

**Why we cache the decision briefly** (10 ms): bursty clients fire
multiple requests within the same millisecond. The L1 cache returns
the *same* decision for all of them, saving 10 Redis round-trips.
The trade-off: a freshly-arrived token might not be visible for 10
ms — fine, in practice.

### 15.3 EVALSHA vs EVAL

The script is registered once (`SCRIPT LOAD` returns a SHA). Each
call uses `EVALSHA` with the SHA — saves network bytes on every
request. On `NOSCRIPT` error (rare; only on a fresh Redis), the
sidecar falls back to `EVAL` and re-registers.

### 15.4 Why not just use `INCR` with a `WATCH`?

The naive distributed answer for fixed-window is:

```python
key = f"fw:{client}:{floor(now/window)}"
count = redis.incr(key)
if count == 1: redis.expire(key, window_sec)
return count <= limit
```

This is **correct** for fixed-window. `INCR` is atomic; the
`EXPIRE` is idempotent (after the first call sets the TTL, later
ones are no-ops or refresh, which is fine).

We use Lua for token bucket because token bucket has *more state*
(tokens + last_refill, with capacity capping) — too complex for one
atomic Redis command.

## Chapter 16 — Step 3: Deep dive — sharding the cluster

### 16.1 Sharding key

**Shard by `hash(clientId)`.** Two consequences:

- **All keys for a single client land on one shard.** Atomic ops "just
  work" — the Lua script is local to the shard.
- **Hot tenants concentrate load.** A loud client puts all their
  traffic on one shard; that shard runs hotter than others.

Sharding by `(clientId, route)` would spread one client across
multiple shards — but then a per-client global limit (across all
routes) is a multi-shard read. Not worth the complexity.

### 16.2 Number of shards

The math: peak QPS / per-shard capacity.

```text
peak QPS = 100,000 req/s
per-shard Redis capacity = ~100,000 ops/s (with Lua scripts)
                  shards = 1 (but no headroom)
```

For safety / hot-key absorption / failover:

```text
shards in production = 5-10
```

Replication factor 2 — each shard has a primary and a replica.
**Total: 10-20 Redis instances** — small footprint.

### 16.3 Hot-tenant sub-sharding

A particular loud client (a major customer with a Twitter bot)
puts 30% of all requests on one shard. That shard runs hot.

Two mitigations:

**Sub-shard the hot client.** For known-hot client IDs, hash to N
keys (`tb:c123:hot:0`, `tb:c123:hot:1`, ...). Sidecar picks one at
random. **Divide the client's allowance by N** so the total stays
correct.

**Migrate the client to a dedicated shard.** Operationally costlier
but cleaner; gives the customer isolated infrastructure (a real
"enterprise-tier" feature).

### 16.4 What about consistent hashing?

The Redis cluster (in cluster mode) uses **hash slots** (a form of
consistent hashing). Adding/removing nodes doesn't re-map the whole
keyspace — only the slots assigned to the leaving/joining node move.
We get this for free by running Redis Cluster.

## Chapter 17 — Step 3: Deep dive — fail open vs fail closed

The most consequential interview question: **what happens when
Redis is unreachable?**

### 17.1 The two extremes

**Fail open (allow on Redis failure).** If we can't check the
limit, we allow the request anyway. Pros: API stays available
during Redis outage. Cons: a Redis outage during an attack means
no rate limiting — exactly when you most need it.

**Fail closed (deny on Redis failure).** If we can't check, we
reject. Pros: safe under attack. Cons: a Redis blip causes a
massive cascading outage.

Neither extreme is right. **The production answer is per-route:**

| Route type | Fail mode |
|---|---|
| Read-mostly (`GET /search`) | Fail open — slight over-allow is fine |
| Expensive (`POST /signup`) | Fail open with a stricter *local* fallback |
| Money / billing (`POST /payments`) | Fail closed — refuse rather than overcharge |
| Anti-abuse (`POST /login`) | Fail closed — never allow unlimited login attempts |

### 17.2 The local fallback bucket

For "fail open" routes, we still want *some* protection during a
Redis outage. The sidecar maintains a **local per-instance token
bucket** as a fallback:

```text
during Redis outage:
   - per-instance allowance: (configured limit) / (instance count)
   - sidecar consumes from this local bucket
   - log "degraded mode"; alert ops
```

This bounds the over-allowance: even if Redis is down, the cluster
can only collectively exceed the limit by ~2× (one bucket per
instance, plus the global one that we briefly forgot).

### 17.3 Circuit breaker around Redis

The sidecar wraps Redis calls in a circuit breaker:

```text
state: CLOSED  → Redis calls flow normally
state: OPEN    → after N failures, stop calling for T seconds
state: HALF_OPEN → after T sec, allow one probe; if success → CLOSED
```

When OPEN, all rate-limit decisions go through the local fallback.
This protects Redis from a retry storm during recovery.

## Chapter 18 — Step 3: Deep dive — multi-region

### 18.1 The choice

| Strategy | How | Trade-off |
|---|---|---|
| **Strict global** | All decisions go to one region's Redis | Adds 50–150 ms RTT to every request — unacceptable |
| **Per-region quotas** | Each region gets share/N of the global limit | Mild overshoot during traffic skews — acceptable |
| **CRDT counters** | Counts converge across regions eventually | Inexact in the short term; tricky to implement |

**Per-region quotas is the standard answer.** A 1000/min global
limit becomes 333/min in each of 3 regions. If one region is heavy,
its clients hit the local quota even while another region has
unused capacity.

Two variants:

- **Static split.** Each region gets 1/N regardless. Simple; can
  leave capacity unused.
- **Dynamic redistribution.** Regions report usage to a central
  service, which rebalances quotas every minute. More accurate;
  more complex.

For the interview, **per-region static split is fine**.

### 18.2 What about CRDTs?

For *counters*, a **PN-Counter** CRDT (positive minus negative) is
the standard data structure. Each region keeps its own positive and
negative counters; the global value is the sum. Replicas exchange
the per-region values; merging is `(max-positive, max-negative)`.

This gives **eventual consistency on the global count** with no
central coordinator. The trade-off: in the short term, two regions
can both think they're under the limit when globally they're over.

Mention CRDTs as the more sophisticated answer; choose per-region
quotas in practice.

## Chapter 19 — Step 4: Wrap up

### 19.1 At 10× scale

10× = 1M req/s. Redis cluster grows to ~50 shards. Lua scripts
still run microsecond-fast. **The architecture doesn't change shape**
— more shards, more sidecars, same diagram.

### 19.2 At 100× scale

100× = 10M req/s. Sub-ms latency at this scale starts demanding
**per-host caching of decisions** ("did this user just succeed 1 ms
ago? assume yes"). The L1 cache absorbs much of the load; Redis is
mostly used for state sync, not per-request checks. Cloudflare's
rate limiter operates roughly at this scale and works exactly this
way.

### 19.3 Failure modes

| Failure | Mitigation |
|---|---|
| One Redis shard down | Replica promoted; affected clients see brief 500s or fall to local fallback |
| Whole Redis cluster down | Local fallback bucket; degraded mode; alert |
| Sidecar pod crash | Other sidecars unaffected; LB routes around |
| Config service down | Sidecars use cached configs (acceptable for minutes/hours) |
| Cross-region replication lag | Each region operates independently; counts converge later |
| Hot tenant burst | Sub-sharding; per-tenant rate budget |
| Bot attack | Fail-closed on critical paths; abuse system tightens limits |

### 19.4 What's out of scope

- **Bot classification.** A separate ML system tells us "this IP is
  malicious"; we just apply a tightened limit.
- **Pricing tier enforcement.** Limits inform billing; the limiter
  doesn't bill.
- **Adaptive rate limits.** A "smart" limiter that adjusts based on
  backend health. Real, complex; out of scope here.

### 19.5 Trade-off summary

| Choice | Take | Pay |
|---|---|---|
| Token bucket default | Smooth bursts; simple | Slightly more complex than fixed window |
| Redis Lua scripts | Atomic, fast, one round-trip | Redis dependency in critical path |
| Shard by `clientId` | Each client's state on one shard; atomic ops | Hot tenants → hot shards |
| L1 cache 10 ms | Absorbs duplicate sub-second hits | New tokens delayed by up to 10 ms |
| Per-region quotas | Cheap; no cross-region latency | Mild global overshoot |
| Fail open by default | Outage doesn't kill the API | Slight protection loss during Redis blip |
| Local fallback bucket | Bounded over-allowance during outages | One more piece of state per instance |
