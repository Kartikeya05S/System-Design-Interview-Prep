# Part IV — Operations

The part most candidates skip. **Failure modes, monitoring, capacity
planning, migration.** This is where the difference between "could
pass the round" and "obviously a senior engineer" lives.

## Chapter 24 — Failure modes in detail

We listed one-liners in chapter 23.4. Let's expand the three that
matter most.

### 24.1 KGS pool exhaustion

**Scenario.** A flash sale's marketing emails launch at 9:00 AM
sharp. 50,000 shortens hit our service in 30 seconds. Each pod's
local batch (1,000 codes) empties; all pods request new batches
simultaneously; KGS workers can't generate codes fast enough; the
pool drops to zero; pods can't issue shorten responses.

**Detection.** The pool's `ZCARD` is monitored; an alert fires when
it drops below 50,000 (the "low water mark" line of defense).

**Mitigation, in priority order:**

1. **Auto-scale KGS workers.** Number of KGS replicas tracks pool
   level inversely (Kubernetes HPA on a custom metric).
2. **Pre-generate large pools** before known traffic events.
3. **Increase per-pod batch size** under sustained high write rate
   so pods request from the pool less often.
4. **Graceful degradation:** if the pool is empty, fall back to
   generating from a *local* counter (lossy on uniqueness — DB
   constraint catches collisions; the user sees a retry).

**Recovery.** Once KGS catches up and the pool refills, no manual
intervention needed.

### 24.2 Redis cache outage

**Scenario.** The Redis cluster's primary nodes all become
unreachable (network partition, failed maintenance, runaway
operation).

**Immediate impact.** Every read now misses to the DB. With 350K
req/s peak, that's 350K req/s arriving at the DB — 10× the planned
post-cache load.

**Mitigation in real-time:**

1. **Per-pod in-process L1 cache** absorbs the most-popular URLs
   for the first ~30 seconds (already in place per chapter 19.5).
2. **Circuit breaker** on the cache client: after N failed
   `GET`s, stop trying to cache for 30 s; go directly to DB.
3. **CDN at the edge** still has its cache; it absorbs whatever
   was already popular at the moment of failure.
4. **Rate limit the DB.** Drop the DB connection pool size so we
   queue at the LB rather than melting the DB.

**Worst case.** A small number of cold URL resolves time out or
return 503. Most users see no impact. We page on-call to restore
Redis.

**Recovery.** Redis comes back; we don't pre-warm (it would itself
hammer the DB). Cache fills naturally with the next reads.

### 24.3 DB shard primary failover

**Scenario.** One DB shard's primary crashes. The 1/N of the
keyspace it owns is temporarily unavailable for writes.

**Detection.** Replication lag alarm; primary health-check failure.

**Mitigation:**

- **Reads.** Continue from the replicas in the same shard. Replica
  may be a few hundred ms behind; for our use case, this is
  invisible.
- **Writes.** Fail with 503 for short codes that route to this
  shard. The shortener service detects via DB error and surfaces
  a clean error to the API caller.
- **Failover.** Promote a healthy replica to primary; redirect
  writes. With Patroni or a managed Postgres service, this happens
  automatically in ~30 seconds.

**Post-recovery.** Old primary is rebuilt as a replica from a backup
or a logical copy from the new primary. May take hours; not on the
critical path.

### 24.4 The mental model for failure modes

Every component has three states: **healthy**, **degraded**, **down**.
For each, define the user-visible behavior:

| Component | Healthy | Degraded | Down |
|---|---|---|---|
| CDN | Hits 85%+; <10 ms | Hits 30–80%; latency rises | Origin sees all traffic |
| Redis | Hits 95%+; <1 ms | Partial cluster down; uneven hit rates | All reads to DB |
| URL DB | <50 ms p99 | Replica lag; reads stale | Reads from cache only; writes fail |
| KGS | Pool >100K | Pool 10K–100K; warnings | Pool empty; shorten fails |
| Kafka | Lag <1 s | Lag growing; alerts | Click events dropped; redirects unaffected |

Memorizing this table is the fastest way to answer follow-up
questions in the wrap-up part of the interview.

## Chapter 25 — Monitoring and alerting

A system this scale has dozens of metrics. The ones that matter most:

### 25.1 The "golden signals"

Google's SRE book canonical four:

| Signal | Why it matters | Example threshold |
|---|---|---|
| **Latency** | User-perceived performance | p99 resolve > 50 ms → page |
| **Traffic** | Demand on the system | QPS deviation > 50% from forecast → page |
| **Errors** | Quality of service | 5xx rate > 0.1% → page |
| **Saturation** | Capacity utilization | DB CPU > 70%, Redis memory > 70% → warn |

### 25.2 Service-specific metrics

Beyond the golden four:

| Metric | Why |
|---|---|
| Cache hit rate (CDN, Redis) | If hit rate drops, capacity becomes a problem |
| KGS pool size | Already discussed |
| Write rate per shard | Detect imbalance; reshard if needed |
| Click event lag (Kafka) | Detects analytics pipeline issues |
| Replication lag per shard | Stale-read indicator |
| Pool exhaustion rate (KGS) | If non-zero, capacity is breaking |

### 25.3 Distributed tracing

Every request gets a trace ID (`X-Request-ID` header propagated
through the stack). Sampling at 1% in production; 100% in staging.

OpenTelemetry / Jaeger / Honeycomb traces show a single resolve
across:

```
CDN edge → LB → resolver pod → cache → DB
```

A slow tail (p99) trace shows exactly where the time went.

### 25.4 Logging

Structured JSON logs (per chapter 7 of the Vol 1 Logging chapter at
scale). Fields:

```json
{
  "ts": "2026-05-28T10:30:00Z",
  "level": "INFO",
  "svc": "shortener",
  "trace_id": "abc-123",
  "req_id": "req-456",
  "endpoint": "POST /v1/urls",
  "user_id": "u-789",
  "short_code": "aB3xQ",
  "latency_ms": 42,
  "result": "201"
}
```

Indexed by Elasticsearch or Loki for ad-hoc queries during
incidents.

### 25.5 Alerts

Alerts wake people up at 3 AM. The bar for an alert is high:
**actionable, urgent, and the person paged can actually fix it**.

Examples that meet the bar:

- 5xx rate > 1% for 5 minutes → page.
- p99 resolve > 100 ms for 10 minutes → page.
- KGS pool < 20K → page.
- Any DB shard primary unreachable for 1 minute → page.

Examples that *don't* meet the bar (these are dashboards, not
alerts):

- Cache hit rate dropped from 95% to 93%.
- Click event lag rose from 500 ms to 2 s.
- One pod restarted.

## Chapter 26 — Capacity planning

A senior engineer doesn't wait for capacity to break. They forecast.

### 26.1 Growth modeling

Most consumer products grow super-linearly. URL shorteners grow with
**social media use**. Standard pattern:

```text
month-over-month growth: ~5% in steady state
                         ~30% during a viral moment (launch, big PR)
```

At 5% MoM compound, the system roughly **doubles every 14 months**.
We plan for 2× headroom on every component.

### 26.2 What to scale and when

The components that scale at different rates:

| Component | Scales with | Watermark |
|---|---|---|
| Shortener pods | QPS | CPU > 60% sustained |
| KGS workers | Write QPS | Pool average < 50K |
| Redis | Working set + QPS | Memory > 70%, CPU > 60% |
| DB shards | Storage growth + write QPS | Storage > 60% per shard |
| CDN bandwidth | Read QPS × payload | Bandwidth > 70% of contract |

We re-evaluate quarterly.

### 26.3 The reshard moment

When do you add a DB shard? Two triggers:

1. **Storage.** When the most-full shard exceeds 60%, add a new
   shard and let consistent hashing redistribute.
2. **Write QPS.** When the busiest shard exceeds 60% CPU.

Resharding is an operation, not a code change. The process:

1. Provision the new shard.
2. Add it to the consistent-hash ring with weight 0.
3. Gradually increase its weight, triggering data migration from the
   donor shards.
4. Once data migration completes, the new shard takes its full share
   of traffic.

With consistent hashing, ~1/N of the data moves; the rest stays put.

### 26.4 Cost modeling

A senior engineer also has the cost story memorized:

| Component | Order of magnitude |
|---|---|
| Shortener pods (compute) | ~$5K/month for 10 pods |
| Redis cluster | ~$8K/month for 6 nodes × 32 GB |
| DB shards | ~$20K/month for 8 shards × Postgres r5.4xlarge |
| CDN bandwidth | ~$30K/month at 350K req/s, ~100 B per response |
| Kafka cluster | ~$5K/month for 5 brokers |
| KGS workers | ~$1K/month |
| **Total** | **~$70K/month** at planned scale |

At 100M new URLs per day, that's **$0.0007 per shorten + resolve**
— well within typical SaaS economics.

## Chapter 27 — Migration story

How do we go from "today's design" to "next year's design" without
downtime?

### 27.1 Adding sharding to an unsharded DB

Phase 1: **Dual-write.** New writes go to both the old monolithic DB
and the new sharded cluster. Reads still go to the old.

Phase 2: **Backfill.** A background job copies historical data into
the sharded cluster.

Phase 3: **Verification.** Sample reads against both; ensure they
agree.

Phase 4: **Cutover.** Reads switch to the sharded cluster. Old DB
becomes a read-only fallback.

Phase 5: **Decommission.** Once we trust the new system for 30 days,
shut down the old DB.

Total time: ~3 months for a large production system. Same approach
as Stripe's, Square's, Uber's published migration stories.

### 27.2 Changing the ID generation strategy

Suppose we want to migrate from counter-based codes to pool-based:

**Strategy.** Keep the existing codes as-is. New codes come from
the new pool. The DB's `short_code` column accepts both formats
since they're both 7-char base62.

**Storage.** The old codes are sequential and guessable; we accept
that as a one-time cost. Some companies migrate by deactivating old
codes and issuing new ones for active URLs — disruptive but cleaner.

**Reads.** Unchanged; both formats resolve through the same lookup.

### 27.3 Adding a new region

Most-common migration. Phases:

1. Deploy the stack in the new region; configure it as a read replica
   for now.
2. Direct N% of read traffic in the new region to the local read
   replica (canary).
3. Once stable, accept writes in the new region (active-active mode
   begins).
4. Conflict resolution kicks in; monitor.

Total time: weeks for design and testing; days for the actual
rollout.

# Part V — Comparison and Revision

## Chapter 28 — How real shorteners actually built theirs

Public talks and engineering blogs give us reference points.

### 28.1 TinyURL (2002)

The original. Architecture details are limited (private company,
no public talks), but the patterns are evident from the user-facing
behavior:

- Codes appear hash-derived (consistent base62 codes for given
  inputs).
- TTL on URLs (deactivation noted by users).
- No public stats endpoint.

Inferred architecture: probably a simple single-region MySQL with
cache. They've been around 20+ years; the simple design has held.

### 28.2 bit.ly

Several public talks. Highlights from their engineering blog:

- **Counter-based codes**, sharded across many counter services
  for write distribution. Each counter service issues a slice of
  the keyspace.
- **High-volume URLs are sampled** for click counting (matching
  our chapter 21.4 advice).
- **Heavy CDN reliance** for popular shorteners.
- **Custom front-end domain** for branded shorteners (`acme.bit.ly`
  or `co.acme/...`).

### 28.3 Twitter t.co

Every URL in every tweet is rewritten through t.co. This is **the
highest-volume shortener in the world** at hundreds of thousands of
QPS.

- **Pre-generated pool** of codes.
- **Aggressive CDN caching** for popular tweets' links.
- **Click events feed Twitter's broader analytics pipeline.**
- **High availability** is paramount — t.co outages have brought
  down link-clicking across Twitter several times in the past
  decade.

### 28.4 What the patterns reveal

Across all three:

- **Reads dominate writes 100:1** (our number is right).
- **Code generation strategy varies** — counter, hash, pool all
  represented in production at different services.
- **CDN is universal** for absorbing popularity spikes.
- **Click counts are always a side path**, never on the URL row.

These reference points are what to mention in the closing minutes of
the interview when the interviewer asks "have you seen any of this
in the wild?".

## Chapter 29 — The interview cheat sheet

A condensed answer to the question "design a URL shortener." Aim for
**this in 45 minutes**:

### Minutes 0–5: clarify

- "Read-heavy, ~100:1 ratio. Sub-50ms p99 reads."
- "Functional: shorten, resolve, custom alias, expiration, click
  counts. Out: accounts, custom domains, malware scanning, edits."
- "100M new URLs/day, 7-char base62 codes."

### Minutes 5–10: back-of-envelope

- "3,500 writes/s peak, 350,000 reads/s peak, 7 TB/year."
- "62⁷ = 3.5T codes — 96 years of headroom."
- "Reads are the design driver."

### Minutes 10–20: high-level design

- Draw: CDN → LB → service → Redis cache → sharded DB.
- Draw: KGS + Redis pool → service local batches.
- Draw: redirect → Kafka → aggregator → click counts DB.
- API: `POST /v1/urls`, `GET /{shortCode}`, plus
  `Idempotency-Key`.
- Schema: `urls(short_code PK, long_url, alias UNIQUE,
  expires_at, is_active)`.

### Minutes 20–35: deep dives (pick two)

**ID generation deep dive:**

- "Pool-based KGS — generators write to a Redis sorted set; pods
  pull batches of 1,000."
- "Bloom filter for fast collision check; DB unique constraint as
  the safety net."
- "Per-pod local batch means crash leaks 1,000 codes — negligible
  in 62⁷."

**Caching deep dive:**

- "Three layers: CDN (head), Redis (middle), DB (tail)."
- "Cache-aside with negative tombstones (60 s TTL on misses)."
- "Hot-key mitigation: client L1 cache + key splitting + request
  coalescing."

### Minutes 35–45: wrap up

- 10× scale: shape unchanged, bigger numbers.
- 100× scale: shard writes by region; tiered storage.
- Failure modes: Redis down → DB serves; KGS down → local
  batches; DB shard down → that slice paused.
- Out of scope: malware, custom domains, account management.

### What separates a strong from a great answer

- **Articulating the 100:1 ratio early** and tying every later
  decision to it.
- **Naming idempotency** with `Idempotency-Key` header (Stripe-style).
- **Naming the negative cache** (not just "we cache").
- **Naming the hot-key trio** (L1, key split, coalesce).
- **Naming Kafka for clicks** instead of writing on the URL row.
- **Multi-region** with eventually-consistent invalidation.
- **Cost modeling** — even a rough number.

## Chapter 30 — Revision card

<div class="revision" markdown="1">

**Revision card — URL Shortener**

**Three numbers**
- Reads:writes = **100:1**.
- Peak reads ≈ **350K req/s**; peak writes ≈ **3.5K req/s**.
- Storage ≈ **7 TB/year**; 7-char base62 keyspace = **62⁷ ≈ 3.5T**.

**LLD**
- Six classes: `ShortenedURL`, `URLValidator`, `ShortCodeGenerator`
  (interface), `URLStorage`, `URLShorteningService`, plus DTOs.
- **Strategy** for code generation (counter / hash / **pool**).
- `synchronized generateUniqueShortCode` for compound check-then-act;
  `AtomicLong` for counters; `ConcurrentHashMap` for storage.
- **Throw on every error path** — no `success: false` responses.
- Hard part: **globally unique code generation**.

**HLD architecture**
- **CDN → LB → stateless service → Redis cache → sharded DB**.
- **KGS + Redis pool** → service pods pull batches of 1,000.
- **Clicks on Kafka side path** → aggregator → counts DB.
- Cache-aside with **negative tombstones**; **hot-key** mitigated
  with L1 + key split + request coalescing.
- **Hash-shard by `short_code`** with **consistent hashing**.

**API surface**
- `POST /v1/urls` with `Idempotency-Key` for safe retries.
- `GET /{shortCode}` → 302 with `Cache-Control: max-age=300`.
- `GET /v1/urls/{code}/stats` from the click counts DB.

**Schema highlights**
- `urls(short_code CHAR(7) PK, long_url TEXT, custom_alias VARCHAR(30)
  UNIQUE, expires_at, is_active)`.
- **No `clicks` column on `urls`** — it would be a write hotspot.
- `click_events` partitioned by day; `url_click_counts`
  denormalized aggregate.

**Failure modes (one-line answers)**
- KGS down → local batches keep shorten working 30 s.
- Redis down → DB serves; L1 absorbs; circuit-break.
- DB shard down → reads from replicas; that slice paused for writes.
- Kafka down → click counts pause; redirects unaffected.

**Multi-region**
- Active-active with per-region KGS slices.
- Async cross-region replication (~50 ms).
- Cache invalidations broadcast via pubsub.

**Trade-off summary**
1. Pool over counter/hash → no collisions, fast issue.
2. Cache-aside over write-through → simpler, eventual on counts.
3. Hash shard over range → even load, single-shard reads.
4. 302 over 301 → re-fetched, counts work.
5. Kafka for clicks → resolve stays sub-ms.

</div>

## Chapter 31 — One last thing: the elevator pitch

If someone in an elevator says "you've been designing URL shorteners
all week — what's the secret?", the answer fits in 30 seconds:

> *"Reads are 100× writes, and the codes have to be globally unique.
> Three layers — CDN, Redis, sharded DB — absorb the read pile in
> decreasing fraction. A key-gen service generates the unique codes
> into a pool that the API pods draw from. Clicks ride a Kafka
> side path so the redirect stays sub-millisecond. Add active-
> active multi-region for global sub-50ms reads, and you've got the
> whole system in one diagram."*

That sentence is the proof of mastery. Everything else in this book
is the explanation of why each clause in it is correct.
