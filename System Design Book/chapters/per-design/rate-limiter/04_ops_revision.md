# Part IV — Operations

## Chapter 20 — Failure modes in detail

We listed one-liners in chapter 19. Let's expand the three that
matter most.

### 20.1 Redis cluster failure during a traffic spike

**Scenario.** A major customer launches a product; their backend
hammers our API at 50K req/s. Mid-spike, Redis fails over to a
replica. For ~5 seconds, sidecars see `READONLY` errors from the
old primary.

**Detection.** Circuit breakers in the sidecars trip almost
immediately (5 consecutive errors).

**Mitigation:**

1. **Circuit breaker OPEN** — stop calling Redis for 30 s.
2. **Local fallback bucket** absorbs the load with per-instance
   quotas. Sidecar logs "degraded mode."
3. **Page on-call** — Redis primary failover is a notable event.
4. **Circuit breaker HALF_OPEN** after 30 s — one probe; success →
   CLOSED, resume.

**Worst case.** During the 30 s outage, per-instance quotas drift.
If the cluster has 20 sidecars each with a 50-token bucket, the
global allowance temporarily becomes 20 × 50 = 1000 tokens for what
was supposed to be a 500-token limit. **2× over-allow** — acceptable.

### 20.2 Hot tenant overload

**Scenario.** Customer C123 launches a viral product. Their app
generates 80% of the total request rate. The Redis shard holding
their counter is at 95% CPU.

**Detection.** Per-shard CPU alarm; per-tenant request-rate alarm.

**Mitigation in real-time:**

1. **Sub-shard the hot tenant.** Sidecars switch to `tb:c123:0`,
   `tb:c123:1`, ..., `tb:c123:9`. Tenant's global allowance is now
   split across 10 keys; load spreads across 10 shards (or 10
   slots on the same shard, which still distributes Lua-script
   load across Redis's I/O threads).
2. **Tighten the tenant's limit.** If they're abusing fair-use,
   reduce capacity from 10K/min to 5K/min until they upgrade
   their plan.
3. **Move to dedicated infrastructure.** For enterprise tier, give
   them their own Redis cluster (premium feature).

**Recovery.** Once their traffic drops, normal sharding resumes.
Sub-sharding can be left in place; it's harmless under low load.

### 20.3 Config service drift

**Scenario.** Someone pushes a config change: free-tier limit
changes from 60/min to 30/min. The config service goes down before
all sidecars pick it up.

**Detection.** Some sidecars are running stale config; others have
the new one. Customer experiences inconsistent rate-limit decisions.

**Mitigation:**

1. **Sidecars use cached config** (TTL 5 min on read; refresh on
   write event).
2. **Eventually consistent** — within 5 min all sidecars converge.
3. **Manual emergency rollback** — if the config push was wrong,
   push the old version. Sidecars converge again.

**Worst case.** Up to 5 minutes of inconsistent rate limiting for
a tenant whose config just changed. Acceptable; documented as
"changes propagate within 5 min."

## Chapter 21 — Monitoring

### 21.1 Golden signals

| Signal | What | Alert threshold |
|---|---|---|
| **Latency** | sidecar → Redis Lua round trip | p99 > 5 ms |
| **Traffic** | total decisions/sec | >2× forecast |
| **Errors** | Redis errors, circuit-breaker trips | >0.1% |
| **Saturation** | Redis CPU, sidecar local-bucket usage | >70% |

### 21.2 Rate-limiter specific metrics

| Metric | Why |
|---|---|
| **Allow rate vs reject rate** | If reject rate spikes, either traffic surged or limits dropped |
| **Per-tenant request count** | Hot-tenant detection |
| **Per-route reject count** | A single route saturating suggests the limit is too tight (or attack) |
| **Degraded-mode count** | Sidecars in local-fallback mode |
| **Lua script duration p99** | Should be < 1 ms; spikes indicate Redis contention |
| **Config-refresh lag** | Sidecars on stale config |

### 21.3 Useful dashboards

- **Per-tenant traffic heatmap.** Top 50 clients by rate; spot
  hot tenants visually.
- **Reject rate per route.** Is a particular route's limit too
  tight?
- **Redis ops/sec per shard.** Imbalance → sub-shard the hot one.

## Chapter 22 — Capacity planning

### 22.1 What scales with what

| Component | Scales with | When to add capacity |
|---|---|---|
| Sidecars / API gateways | API QPS | CPU > 60% sustained |
| Redis shards | Decision QPS | Per-shard CPU > 60% |
| Memory per shard | (clients × routes) | Memory > 70% |
| Config service | Config update rate | Rarely the bottleneck |

### 22.2 Cost modeling

At 100K req/s peak, our planned capacity:

| Component | Order of magnitude |
|---|---|
| Redis cluster (10 nodes × cache.r6g.xlarge) | ~$5K/month |
| Sidecars (compute) | bundled with API gateway costs |
| Config service | < $1K/month |
| **Total dedicated to rate limiting** | **~$6K/month** |

At 100K req/s, that's **$0.0001 per limit check** — well below
the cost of a single backend request the limiter protects.

## Chapter 23 — Migration story

### 23.1 Adding rate limiting to an unprotected API

Phase 1: **Observation mode.** Deploy the limiter but **don't
enforce** — log decisions only. See actual traffic patterns.

Phase 2: **Set limits from observation.** Based on real p99 traffic,
set limits at 2× of observed (lots of headroom).

Phase 3: **Soft launch.** Enforce on a small percentage of clients
(e.g., new free-tier signups only).

Phase 4: **Full enforcement.** Roll out to all clients. Document
the limits.

Phase 5: **Tune.** Adjust based on customer feedback and metrics.

### 23.2 Changing the algorithm

Suppose we want to migrate from fixed-window to token-bucket. The
sidecar's Strategy abstraction means:

1. **Add the new strategy as an option** alongside the old.
2. **Per-tenant config** chooses which one.
3. **Migrate tenants in waves.** Free-tier first; observe; enterprise
   tier last.
4. **Remove the old strategy** once nobody uses it.

The same Strategy pattern that makes this clean in the LLD makes
it clean at production scale.

# Part V — Comparison and Revision

## Chapter 24 — How real rate limiters are built

Public talks and engineering blogs give us reference points.

### 24.1 Stripe

Stripe's rate limiter is famous in industry:

- **Token bucket** algorithm.
- **Multi-dimensional limits**: per-API-key, per-endpoint, per-IP,
  all checked simultaneously (any one rejecting → 429).
- **Redis-backed with Lua scripts**, exactly as we've designed.
- **Cost-aware**: expensive endpoints consume more tokens than
  cheap ones. (We mentioned this as an extension.)
- **Helpful headers** on every response: `X-RateLimit-*` and
  `Retry-After`.

Source: Stripe's engineering blog post "Scaling Your API with Rate
Limiters" (2017).

### 24.2 GitHub

GitHub's rate limiter:

- **Fixed window**, 5,000 req/hr per token.
- **Per-resource limits**: searching has its own (lower) limit.
- **GraphQL has cost-based limits** — a complex query costs more
  points.
- **Documented in detail** at `docs.github.com/rest/overview/resources-in-the-rest-api`.

### 24.3 AWS

AWS API Gateway:

- **Token bucket per account, per region, per API**.
- **Configurable burst and steady-state rates**.
- **Throttles return 429**.
- **Implementation is closed-source**, but the documented behavior
  matches a token bucket exactly.

### 24.4 Cloudflare

Cloudflare's rate limiter (the edge rate limiting product):

- **Sliding window counter** (per chapter 7.3).
- **Edge-distributed** — decisions made at the PoP, not centrally.
- **Eventual global counts**, per-PoP exact.
- **Custom Workers** can implement bespoke logic.

### 24.5 What the patterns reveal

Across all four:

- **Token bucket dominates**, with fixed/sliding window for
  simpler use cases.
- **Multi-dimensional limits** are the norm (per-key, per-IP, per-
  endpoint).
- **Redis or Redis-like in-memory store** for the counter.
- **Atomic operations** (Lua scripts or atomic Redis commands).
- **Helpful response headers** — every public API gets this right
  or has angry developers.

## Chapter 25 — The interview cheat sheet

A condensed answer to "design a rate limiter," targeted at 45
minutes.

### Minutes 0–5: clarify

- **Functional:** allowed/rejected per request, multiple algorithms,
  per-tenant configurable, `429 + Retry-After` on reject.
- **Non-functional:** sub-ms latency, HA, mild global overshoot OK.
- **Scale:** 100K req/s peak, 10K clients, 50 routes.

### Minutes 5–10: back-of-envelope

- "Limiter sees every request, including rejected ones."
- "State is tiny: 80 MB total. Memory is never the bottleneck."
- "Capacity is in ops/sec; shard for ops throughput."

### Minutes 10–20: algorithms

- "Three options: fixed window (cheap, boundary problem), sliding
  window (exact, O(R) memory), token bucket (default — smooth,
  O(1), bursts allowed)."
- "Token bucket wins almost always."

### Minutes 20–35: distributed design

- "Sidecar in API gateway; Redis cluster sharded by `clientId`."
- "Atomic Lua script for refill + check + decrement."
- "L1 cache 10 ms in sidecar for sub-second bursts."
- "Circuit breaker around Redis; local fallback bucket on failure."

### Minutes 35–45: wrap up

- "Fail open for read-heavy; fail closed for billing/auth."
- "Per-region quotas; mild global overshoot acceptable."
- "Hot tenant: sub-shard their key."
- "10× scale → more shards; 100× → more aggressive L1 caching."

### What separates a strong from a great answer

- **Naming the boundary problem** in fixed-window.
- **Naming Lua as the atomic primitive** (not "we'll use locks").
- **Local fallback bucket** for fail-open routes.
- **Per-region quotas** for multi-region.
- **Helpful headers** on every response, not just rejects.

## Chapter 26 — Revision card

<div class="revision" markdown="1">

**Revision card — Rate Limiter**

**Three numbers**
- 100K req/s peak; limiter sees all of them.
- 80 MB total state across 10K clients × 50 routes.
- Latency budget: < 1 ms p99 added.

**LLD (single-process)**
- Five classes: `RateLimitingStrategy` (abstract) + 3 concrete +
  `RateLimitingService`.
- **Strategy** pattern; new algorithms drop in.
- **Default algorithm: token bucket** (O(1), smooth, allows bursts).
- Method-level `synchronized` for the entire compound op (refill +
  check + decrement). Atomic primitives alone aren't enough.

**HLD (distributed)**
- **Sidecar in API gateway** does the decision; **Redis cluster
  sharded by `clientId`** holds the counters.
- **Atomic Lua script** per Redis shard — one round-trip, no race.
- **L1 cache in sidecar** (10 ms TTL) absorbs sub-second bursts.
- **Circuit breaker** around Redis; **local fallback bucket** on
  failure (fail-open for read-heavy; fail-closed for billing).
- **Per-region quotas** (static 1/N split) for multi-region; mild
  global overshoot acceptable.
- **Hot tenant**: sub-shard their key across N counters.

**API contract**
- `Retry-After` header in seconds on 429.
- `X-RateLimit-Limit/Remaining/Reset` on every response.
- Documented limits per tier.

**Failure modes**
- Redis down → local fallback, degraded mode.
- Hot tenant → sub-shard or dedicated cluster.
- Bad config → cached config + slow rollout.

**Trade-off summary**
1. Token bucket over others → smooth bursts.
2. Redis Lua over locks → fast, atomic, single round-trip.
3. Hash shard `clientId` → atomic per client.
4. L1 10 ms cache → absorbs bursty clients.
5. Per-region quotas → no cross-region latency.
6. Fail-open default → outage doesn't kill API.

</div>

## Chapter 27 — The elevator pitch

> *"A rate limiter sits in front of every API, decides allow/reject
> per request, and protects the backend. Token bucket is the default
> algorithm — O(1) memory, smooth, allows bursts. State lives in
> Redis, sharded by client; the check-and-decrement is one atomic
> Lua script per shard. A 10ms L1 cache in the API gateway absorbs
> sub-second bursts. Fail open with a local fallback bucket so a
> Redis outage doesn't kill the API. Per-region quotas for
> multi-region; mild global overshoot is acceptable."*

Recite that and you've covered the design.
