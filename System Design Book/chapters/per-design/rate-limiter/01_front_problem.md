<div class="title-page">
<div class="title">Rate Limiter</div>
<div class="subtitle">A Complete System Design — LLD to Production HLD</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

A rate limiter sits in front of an API and decides whether each
incoming request gets through. It is the smallest service in the
stack by line count, and one of the most consequential — it protects
every downstream system, and it is the model problem for almost every
distributed-systems trade-off we care about.

This book takes one rate limiter from the object diagram on a single
machine to the production architecture absorbing a million requests
per second across regions. As with the other per-design books in this
series, we follow two ladders:

- **The LLD ladder.** A `RateLimitingStrategy` interface with three
  concrete algorithms; correct concurrency under contention; clean
  tests.
- **The HLD ladder.** A stateless rate-limit sidecar in front of every
  API gateway; a Redis cluster holding the counters; an atomic Lua
  script as the source of truth; per-region quotas with eventual
  reconciliation when partitions heal.

The clean LLD survives the trip; the in-memory `AtomicLong` becomes
a Redis counter mutated by a Lua script, but the algorithm is the
same — that's the whole point.

We follow **Alex Xu's four steps** for the HLD half — scope → high-
level design → deep dive → wrap-up — and the six-step LLD playbook
for the LLD half.

> **Who this is for.** Engineers preparing for 4 YOE system-design
> rounds. Deep enough to handle every follow-up; tight enough to
> revise from the night before.

## How to read this book

- **Part I (Problem)** gets the requirements, scope, and three
  numbers that drive the design.
- **Part II (LLD)** is the single-process answer — three algorithms,
  the Strategy pattern, atomic check-and-decrement.
- **Part III (HLD)** is the distributed answer — Redis + Lua, per-
  region quotas, hot-tenant mitigation, the fail-open/fail-closed
  decision.
- **Part IV (Operations)** is monitoring, capacity, failure modes,
  and the cost story.
- **Part V (Revision)** is the night-before pass.

# Part I — The Problem

## Chapter 1 — Why we need a rate limiter

A rate limiter is the small valve in front of an API that throttles
clients so the system stays alive, fair, and predictable. It is a
**load-management** layer (keeps slow downstream services from being
overrun), an **abuse-control** layer (stops scrapers and credential
stuffers), a **fairness** layer (one noisy tenant can't starve the
quiet ones), and a **billing** layer (free-tier customers can only
make N requests per minute).

Without one, every API has the same three failure modes the first time
it gets press attention:

1. **A flash crowd melts the database.** Backend services queue;
   queues fill; cascading failure.
2. **A single buggy client retries in a tight loop** and consumes
   100% of one shard's capacity.
3. **A spammer or bot iterates through user enumeration**, expensive
   per call.

A rate limiter sits in front of *every public endpoint* in modern
APIs — yours, ours, Stripe's, AWS's, GitHub's, Cloudflare's. It is
not an optional component. It is essentially **free at low traffic and
infrastructure-critical at high traffic.**

### Where the limiter lives architecturally

```text
   client ─▶ DNS / CDN ─▶ Load balancer ─▶ ┌──────────────────────┐
                                            │ Rate limiter         │
                                            │ (library / sidecar / │
                                            │  edge worker)        │
                                            └──────────┬───────────┘
                                                       │ allow?
                                          ┌────────────┴────────────┐
                                          │                          │
                                       ALLOWED                  REJECTED
                                          │                          │
                                          ▼                          ▼
                                  forward to backend         HTTP 429 + Retry-After
```

**Reading the diagram.** The rate limiter is positioned **before** the
backend service. The decision is "allow or reject" on a per-request
basis. Allowed requests proceed unchanged; rejected requests get an
HTTP `429 Too Many Requests` with a `Retry-After` header telling the
client when it can safely try again. The limiter is **stateless from
the request's perspective** — it's the *counters* that carry state,
and we'll see they live in Redis, not in the limiter process itself.

### A historical note

The conceptual idea predates HTTP. **Token bucket** (the algorithm we
end up recommending) was first formalized for telecommunication
networks in the 1980s; **leaky bucket** is its older cousin. The
ASCII-art version of both is older still. What's new in the last
twenty years is the *distributed* implementation — getting the
algorithm right when the counters live across a cluster of nodes,
each of which might fail.

## Chapter 2 — Clarifying requirements (Alex Xu, Step 1)

The opening move in any HLD interview is to prune the problem. For a
rate limiter, three minutes of scoping shapes the entire design.

### Functional requirements

**Must-have**

- **Decide per request**: allowed or rejected, given a key
  (typically `clientId` or `(clientId, route)`).
- **Multiple algorithms** behind one interface — at minimum
  fixed-window, sliding-window, and token-bucket.
- **Configurable limits** per key: capacity, refill rate, window size.
- **Standard response on rejection**: HTTP `429` with
  `Retry-After: <seconds>` header.

**Should-have**

- **Distinct limits per route** — e.g., 1000/min on `GET /search`
  vs 60/min on `POST /signup`.
- **Hierarchical limits**: per-user, per-IP, per-tenant — applied
  together with an "any-limit-blocks" rule.
- **Soft limits** that emit a warning header but don't block, for
  ramp-up.

**Nice-to-have (mostly out of scope here)**

- **User-aware throttling** that ramps with reputation / trust.
- **Cost-based limits** (a query costs more than a status check).
- **Approval queues** for excess traffic (pay-to-skip-the-line tiers).

### Non-functional requirements

These are the qualities that *shape the entire design*.

| Quality | Target | Why |
|---|---|---|
| **Latency overhead** | < **1 ms** per request (p99) | The limiter is in the critical path of *every* request |
| **Availability** | **Higher than the backend it protects** | If the limiter is down, the system is effectively down |
| **Throughput** | Scales to N × the backend QPS | Limiter touches every request, including rejected ones |
| **Consistency on counters** | **Eventually consistent across regions; strict per-shard** | Mild overshoot across regions is acceptable; hard undershoot is not |
| **Fairness** | One client's storm must not starve another | Per-key isolation is mandatory |
| **Configurability** | Limits per (tenant, route) hot-pluggable | Rate limits change weekly in production; redeploying is not OK |

Two qualities dominate. **Name them out loud:**

> *"This is a high-availability, latency-sensitive system where
> approximate global counters are acceptable but strict per-shard
> atomicity is mandatory."*

That sentence is the compass of the design. Every later decision
should round back to one of those four phrases — **high-availability,
latency-sensitive, approximate-global, atomic-per-shard.**

### Assumptions worth saying

1. **Identity is established upstream.** The limiter is given a
   `clientId` already; authentication is somebody else's problem.
2. **The clock is roughly correct.** NTP-synchronized within
   ~50 ms. Wider drift breaks time-windowed algorithms.
3. **The pre-limiter path adds < 10 ms.** Network from edge to
   limiter; otherwise our sub-ms internal budget is meaningless.
4. **Limits are static-ish.** They change weekly, not per request.
   We can cache config aggressively.
5. **One denomination of limit per request.** A single request
   consumes one "token" — we don't model variable-cost requests (this
   is a real extension, mentioned in Part V).

### Out of scope (and why)

| Excluded | Why |
|---|---|
| Identity / authentication | Belongs upstream; limiter takes the `clientId` as input |
| Tier billing | Limits inform billing but aren't billing |
| Pricing logic for "skip the line" | A separate business concern |
| Bot / abuse classification | Separate ML system; we just enforce decisions it makes |
| Per-region geographic routing | Network layer, not the limiter |

Saying these earns credibility — you've shown you can find the
system's edges.

## Chapter 3 — Back-of-envelope estimation

Three numbers tell us almost everything about the architecture.

### The first number: total request QPS

> **The API serves 100,000 requests/second at peak**, across
> **10,000 active clients**.

The rate limiter sees **every one** of those — including ones it
will reject. So the limiter QPS *equals* the upstream QPS:

```text
limiter QPS at peak = 100,000 req/s
```

A single Redis node does **~100,000 ops/sec** comfortably (Redis is
single-threaded per shard, but each op is microseconds). We will
need at least one shard purely for capacity; in practice 4–5 for
headroom. **The cluster size is determined by Redis capacity, not
the limiter itself.**

### The second number: state size per key

Each rate-limit state is small. For a token bucket:

```text
key (composite, e.g. "tb:c123:get_search")  ≈ 40 B
hash fields (tokens, last_refill)            ≈ 40 B
Redis hash overhead                          ≈ 80 B
                                  total      ≈ 160 B per (client, route)
```

For a sliding-window log it can be larger (one entry per recent
request):

```text
80 B per timestamp × N requests in window  → 8 KB per active key for N=100
```

This is why **token bucket is the production default** — O(1) state
regardless of traffic.

### The third number: total memory

For 10,000 clients × 50 routes × 160 B (token bucket):

```text
total state = 10,000 × 50 × 160 B = 80 MB
```

**80 MB total.** Fits in one Redis node ten times over. Memory is
*never* the bottleneck for a rate limiter — only ops/sec and latency.

### What the numbers tell us

Three observations that pre-decide the architecture:

1. **The limiter sees every request.** Its throughput must equal the
   API's throughput. Capacity in ops/sec drives sharding, not data
   volume.
2. **State per key is tiny.** No fancy partitioning required by
   memory; we shard purely for op-throughput.
3. **Latency is the king constraint.** Sub-ms per request — anything
   more and the limiter visibly slows the API.

Three sentences. Memorize them. Every later decision rounds back to
one of these.

### A fourth number: limits themselves

The product owner says: "Free tier = 60 requests/minute. Pro tier =
1000 requests/minute. Enterprise tier = 10,000 requests/minute."

```text
free      : 1 req/sec average; bursts up to 60
pro       : ~17 req/sec average; bursts up to 1000
enterprise: ~167 req/sec average; bursts up to 10,000
```

Note that **bursts are usually allowed up to the per-minute limit**
even at low average rates — a tier with "60 requests/minute" can
fire all 60 in the first second of the minute and then idle. That
shape is **exactly what the token bucket is for**.

## Chapter 4 — The one-sentence summary

If you have to compress Part I to one sentence:

> *"We're building a high-availability, sub-millisecond rate
> limiter that absorbs 100,000 req/s of decisions across 10,000
> clients, with token-bucket as the default algorithm, Redis with
> atomic Lua scripts as the counter store, and per-region quotas
> for the multi-region case."*

That sentence is the elevator pitch for everything that follows.
