# The HLD Interview Playbook

If LLD is "carve the world into objects," HLD is "carve the world into
services." The questions get bigger — *design Twitter*, *design Uber*,
*design a distributed rate limiter* — but the structure of a good answer is
remarkably small and consistent. Alex Xu calls it the four-step approach. We
use the same backbone for every chapter in Part II.

## The four-step method

<pre class="diagram">
   ┌─────────────────────────────────────────────────────────────┐
   │  STEP 1 ─ Understand the problem and establish scope        │
   │           Functional + non-functional requirements          │
   │           Back-of-envelope numbers                          │
   │                                                             │
   │  STEP 2 ─ Propose a high-level design and get buy-in        │
   │           Boxes-and-arrows diagram                          │
   │           API contract                                      │
   │           Data model / schema                               │
   │                                                             │
   │  STEP 3 ─ Design deep dive                                  │
   │           Pick the bottleneck or hardest piece              │
   │           Scaling, caching, sharding, consistency           │
   │                                                             │
   │  STEP 4 ─ Wrap up                                           │
   │           Trade-offs, what would change at 10× scale,       │
   │           failure modes, operational concerns               │
   └─────────────────────────────────────────────────────────────┘
</pre>

The trap most candidates fall into is rushing to step 2. The interviewer cares
more about how well you scope the problem than how many AWS services you can
name. **Spend a solid five minutes on step 1.**

## Step 1 — Scope, requirements, and back-of-envelope

### Functional requirements

A bullet list of what the system *does*, not how. For a URL shortener:

- Shorten a long URL to a short code.
- Resolve a short code back to its long URL.
- Optional: custom alias; expiration; click analytics.

Always ask: *what's in scope, what's out?* If you say "out of scope: rotating
short codes after deletion," you've earned credibility — you've shown you can
see the system's edges.

### Non-functional requirements

The qualities. This is where the design diverges:

| Quality | Question to ask |
|---|---|
| **Scale** | DAU? Reads/sec? Writes/sec? Peak vs average? |
| **Availability** | What's the cost of being down? 99.9% (≈ 8h/yr) or 99.99% (≈ 52min/yr)? |
| **Consistency** | Must every read reflect the latest write, or is eventual OK? |
| **Latency** | p99 budget? 50ms for serving, 200ms for posting, 2s for analytics? |
| **Durability** | Can we lose any of this data? (Payments: no. Click counts: maybe.) |

Two of these always dominate. Name them: *"This is a read-heavy, eventually
consistent system."* That sentence makes the next two steps fall out.

### Back-of-envelope estimation

You don't need to memorize huge tables. You need three numbers and three rules:

**Numbers worth memorizing**

- 1 day ≈ 86,400 seconds. (Used: convert daily volume → QPS.)
- 1 KB chars ≈ 1 KB (ASCII); UTF-8 averages ~1–4 B/char depending on language.
- 1M ops/sec is feasible on a beefy server for cache reads; 10K ops/sec for
  random-write to a single SQL DB is realistic; 100K ops/sec for a single
  partition is aggressive.

**Latency cheat-sheet**

| Operation | Order of magnitude |
|---|---|
| L1 cache hit | ~1 ns |
| Main memory | ~100 ns |
| SSD random read | ~100 µs |
| Same-datacenter network round-trip | ~0.5 ms |
| Cross-region round-trip | 50–150 ms |
| Disk seek (HDD) | ~10 ms |

**Three rules**

1. **Round up the average; multiply by a peak factor of ~3.** Real traffic isn't
   uniform.
2. **Compute read QPS and write QPS separately.** They live on different paths.
3. **Multiply users × actions × bytes → bytes/sec → bytes/year.** Storage is a
   surprise more often than CPU is.

### A worked back-of-envelope: URL shortener

- 100M new URLs/day. → 100M / 86,400 ≈ **1,160 writes/sec** average; peak ~3.5K.
- Read:write ratio for short URLs is famously ~100:1. → **116K reads/sec**
  average; peak ~350K.
- Each record ≈ 100 B (short code, long URL, timestamps, owner). 100M/day ×
  365 × 100 B ≈ **3.6 TB/year** of new data.

Three numbers and you already know: this is **read-heavy** (cache aggressively),
storage is **moderate** (one beefy DB cluster is plenty for years), and writes
are **easy** (any modern DB can do 4K/sec). The shape of the design is decided.

## Step 2 — High-level design

A clean step-2 answer always has three artifacts:

1. **A boxes-and-arrows diagram** of services and stores.
2. **An API contract** (a handful of endpoints — verbs, paths, payload shapes).
3. **A data model**: 2–4 tables/collections with their keys.

### The reusable boxes

Most systems are some subset of this picture:

<pre class="diagram">
   client ─▶ CDN ─▶ Load Balancer ─▶ Stateless app tier ─▶ Cache ─▶ Database
                                            │                         │
                                            ▼                         ▼
                                    Message queue ──▶ Async workers ──▶ Object store
</pre>

Each box is one of these roles:

| Box | What it does | Common choices |
|---|---|---|
| CDN | Cache static + popular dynamic responses near users | CloudFront, Cloudflare |
| Load balancer | Spread traffic across stateless app servers | NLB, Envoy, Nginx |
| App tier | Stateless request handling; horizontal scaling | EC2, K8s pods |
| Cache | Hot data, sub-ms reads | Redis, Memcached |
| Database | Source of truth | Postgres / MySQL / DynamoDB / Cassandra |
| Queue / Stream | Decouple writes from slow downstream work | Kafka, SQS, RabbitMQ |
| Object store | Big blobs (images, logs) | S3, GCS |

A good HLD reuses these blocks — you're not inventing infrastructure, you're
*assembling* it. The next chapters show which pieces fit which problem.

### The API contract

Three rules earn you trust here:

- **Resource-oriented.** `POST /urls`, `GET /urls/{code}` — not
  `POST /createUrl`.
- **Idempotent writes when reasonable.** Same client retry should not create
  two records. (We'll spend a whole section on this.)
- **Pagination, not "give me everything".** `?limit=50&cursor=…`.

### The data model

Two or three tables, with primary keys called out, beats a 12-column ERD. For
the URL shortener:

```
urls (PK short_code, long_url, owner_id, created_at, expires_at, alias)
```

That's it. Don't invent columns the requirements don't justify. Mention the
indexes you'd add: `alias` (unique), maybe `owner_id`.

## Step 3 — Deep dive

This is where strong candidates separate from average ones. Pick the **one
hard part**, name it, and design through it. Three are most common:

### 3a. Scaling reads — caching strategies

| Strategy | When to use | Trade-off |
|---|---|---|
| **Cache-aside** (read-through on miss) | Default. Simple. | First read after a write is stale. |
| **Write-through** | When freshness matters and write rate is low | Slower writes; cache always consistent. |
| **Write-behind** | High write rate, can tolerate data loss in cache | Risk of losing un-flushed writes. |
| **Refresh-ahead** | Hot keys with predictable expiry | Wasted refreshes for cold keys. |

Cache eviction is almost always LRU (sometimes LFU for read-pattern-driven
workloads). Cache *consistency* under writes is the harder question — invalidate
on write, don't try to update the cache in place.

### 3b. Scaling writes — partitioning (sharding)

Two flavors:

- **Hash partitioning** by a key. Distributes load evenly; range queries become
  expensive (they hit every shard).
- **Range partitioning** by a key. Range queries are cheap; hot ranges become
  bottlenecks.

The classic gotcha is **resharding**. If you hash by `userId % N` and add a
shard, *most keys move*. **Consistent hashing** fixes this: only `1/N` of keys
move when a node is added. The Distributed Toolkit chapter draws it out.

### 3c. Consistency vs availability — choosing where to land

The CAP theorem in one breath: when the network partitions, you either keep
serving stale data (AP) or refuse to serve (CP). Real systems pick per-feature:

- **Payments, inventory deduction, seat booking** → CP. Refuse the operation;
  ask the user to retry.
- **Feeds, search, click counts, recommendations** → AP. Show a slightly stale
  view; reconcile later.

For each design in Part II, the answer to "what's your consistency model?"
should be a single sentence. The chapters will give you that sentence.

## Step 4 — Wrap up

Three short closers, in this order:

1. **What's the bottleneck at 10× current scale?** Always have one. ("At 10×
   writes we'd have to shard by `userId` and route through a tier of partition
   coordinators.")
2. **Failure modes.** What happens when the cache is cold? When a partition
   becomes hot? When a downstream service times out? Mention idempotency,
   retries with back-off, and dead-letter queues.
3. **What's out of scope?** Re-state what you deliberately ignored. (Multi-region
   active-active is the most common.)

## A common-question quick-reference

| Topic | One-liner answer to keep in your back pocket |
|---|---|
| "How do you generate unique IDs at scale?" | Twitter Snowflake: 41-bit timestamp + machine id + per-ms sequence → sortable, distributed. |
| "How do you avoid a thundering herd on cache miss?" | Add a per-key lock or short jittered TTL on the *miss marker*. |
| "What's your replication model?" | Async leader-follower for read scale; quorum (Raft/Paxos) for the metadata that must agree. |
| "How do you make a write idempotent?" | Client-supplied request id; service stores `(request_id → result)` for N hours. |
| "How do you do rate limiting in a cluster?" | Token bucket in Redis with an atomic Lua script; accept slight over-limit during failover. |
| "How do you do search?" | Inverted index in Elasticsearch / Solr; postings list per term; TF-IDF or BM25 scoring. |
| "How do you stream events?" | Kafka partitions per topic, consumer groups, offsets stored per partition. |

You'll see each of these in detail in Part II — but knowing the one-liner means
you never freeze.

<div class="revision" markdown="1">

**Revision card — The HLD Playbook**

- **Four steps:** scope+envelope → high-level design → deep dive → wrap-up.
- **Always compute three numbers:** read QPS, write QPS, storage/year.
- **Two qualities dominate.** Name them in one sentence ("read-heavy,
  eventually consistent").
- **High-level design = boxes + API + data model.** Three artifacts.
- **Deep dive = the one hard part.** Caching, sharding, or consistency.
- **CP for money/inventory; AP for feeds/counts.**

</div>
