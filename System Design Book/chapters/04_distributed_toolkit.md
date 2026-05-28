# Distributed Systems Toolkit

This is the concept primer that every Part II chapter leans on. Each section is
short on purpose — just enough to recognize the idea, draw the right diagram,
and call out the trade-off. The full treatment shows up in the chapters that
need it.

## Scaling: vertical vs horizontal

- **Vertical (scale up).** Bigger machine. Easy until it stops being possible —
  there's an upper bound, and big single nodes are expensive per unit of work.
- **Horizontal (scale out).** More machines. Cheaper per unit, no upper bound in
  theory, but you inherit the distributed-systems tax: coordination, failure,
  partial successes.

> **Rule of thumb.** Scale up the stateful tier (databases) as far as is
> cheap; scale the stateless tier (app servers) out without thinking.

## Load balancing

A load balancer (LB) accepts client traffic and routes it across N stateless
servers. The chapters in Part II treat it as one box; the questions worth
knowing:

| Question | Common answer |
|---|---|
| Layer 4 or Layer 7? | L7 (HTTP) for content-aware routing; L4 (TCP) for raw throughput. |
| What algorithm? | Round-robin or least-connections by default; consistent-hash on a header for sticky-ish routing. |
| How does it know a server is healthy? | Periodic health checks (`GET /healthz`); circuit-break on failure rate. |
| What about session stickiness? | Prefer none — keep app tier stateless. If you need it, use cookie-based affinity. |

## Caching

A cache is just a faster, smaller copy of the source of truth. Two questions
dominate every interview:

### Where does the cache sit?

<pre class="diagram">
   client ─▶ CDN ─▶ Reverse-proxy cache ─▶ App server ─▶ In-process cache
                                                            │
                                                            ▼
                                                     Remote cache (Redis)
                                                            │
                                                            ▼
                                                         Database
</pre>

The closer to the user, the faster — and the harder to invalidate. Pick the
nearest level that you can keep coherent.

### What's the consistency story?

| Strategy | How it works | Risk |
|---|---|---|
| **Cache-aside** | App reads from cache; on miss, loads from DB and populates. Writes go to DB and invalidate cache. | Read-after-write may serve stale until invalidation propagates. |
| **Write-through** | Writes go through the cache, which updates DB synchronously. | Slower writes; cache and DB always agree. |
| **Write-behind** | Writes go to the cache; cache asynchronously flushes to DB. | Risk of losing un-flushed writes on cache failure. |
| **Read-through** | Cache library handles the miss itself (loader function). | Same as cache-aside, hidden inside the library. |

The default is **cache-aside with invalidate-on-write**. Reach for the others
only when the write profile demands it.

### Eviction and TTL

- **LRU** by default. Good for most workloads.
- **LFU** when access patterns are stable and you can amortize the frequency
  counts.
- **TTL** is your friend — it caps how stale any cache entry can be. A short
  TTL on hot keys can save you from the invalidation problem entirely.

## Database replication and sharding

A single DB scales reads with **replication** and scales writes with
**partitioning** (sharding).

### Replication

<pre class="diagram">
              writes
   client ─────────────▶ ┌──────────┐
                         │  Leader  │ ── async log ──▶ ┌──────────┐
                         └──────────┘                   │ Follower │
                                  └── async log ──────▶ │ Follower │
                                                        └──────────┘
   reads can hit followers (eventually consistent)
   reads can hit the leader (strongly consistent)
</pre>

- **Leader-follower (async).** Most common. Reads scale; followers can lag.
- **Multi-leader.** Two regions both accept writes. You now have conflict
  resolution to design — usually last-writer-wins with vector clocks, or
  CRDTs.
- **Quorum-based (e.g. Cassandra, DynamoDB).** Writes succeed when *W* replicas
  ack; reads succeed when *R* replicas agree; if `W + R > N`, reads always see
  the latest write.

### Sharding

Partition the data so each shard owns a slice.

| Sharding key | Good for | Bad at |
|---|---|---|
| **Hash of `userId`** | Even load distribution | Cross-user range queries |
| **Geographic region** | Locality; data residency | Hotspots (one region peaks) |
| **Time bucket** | Time-series, log-style data | Latest bucket is hot |

**The painful part is resharding.** Adding a node with naive `hash mod N`
moves most keys. **Consistent hashing** keeps that to ~1/N.

### Consistent hashing in one picture

<pre class="diagram">
        0
        │
    ┌───┴───┐
    │       │   Servers and keys are hashed onto the same ring.
    │   ●A  │   A key "lives on" the next server clockwise.
    │       │   Adding a node only moves the keys between
    │ ●K1   │   the new node and its predecessor.
    │       │
    │   ●B  │
    │       │   Virtual nodes (multiple positions per server)
    │  ●K2  │   smooth out the distribution.
    │       │
    │   ●C  │
    └───────┘
</pre>

The chapters on URL Shortener, Pub/Sub, and Search Engine all touch this.

## Consistency models

The CAP theorem says: under a network partition, you pick consistency *or*
availability. Real systems pick per operation. The vocabulary:

| Model | Promise | Where you'd use it |
|---|---|---|
| **Strong / Linearizable** | Every read sees the latest write, globally. | Payments, inventory deduction, seat booking. |
| **Sequential / Causal** | Operations from one client appear in order. | Most user-facing apps. |
| **Read-your-writes** | A user always sees their own latest writes. | Profile/settings pages. |
| **Eventual** | Replicas converge if writes stop. | Feeds, search indexes, analytics, click counts. |

> **Default landing.** Take eventual consistency for free wherever you can. Pay
> for stronger guarantees only on the operations that money or correctness
> depends on.

## Messaging: queues vs pub/sub vs streams

Three things that all "send a message," with different shapes:

| Primitive | Semantics | Use case |
|---|---|---|
| **Queue** (RabbitMQ, SQS) | One producer → one consumer (per message); message disappears once acked. | Task offload, retries with back-off. |
| **Pub/Sub** | One producer → many subscribers; each subscriber gets a copy. | Fan-out (e.g. an event to N services). |
| **Log / stream** (Kafka, Kinesis) | Append-only log per topic, partitioned, retained; consumers read by offset. | Event sourcing, replayable pipelines, exactly-once-ish processing. |

Kafka deserves special mention: it *acts like* pub/sub but is really a
partitioned, durable log. Multiple consumer groups can independently read the
same partitions at different offsets. The Pub/Sub chapter unpacks the model.

## Idempotency, retries, and back-off

Every distributed system must assume failure. The minimum safe set of habits:

- **Idempotency keys.** Client supplies a unique `request_id`. Server stores
  `(request_id → result)` for N hours. A retry returns the cached result, never
  re-runs the operation. This is the difference between a single payment and
  three.
- **Retries with jittered exponential back-off.** Naive retry storms kill the
  service you're trying to talk to. `delay = base * 2^attempt + random(0, base)`.
- **Circuit breakers.** After K consecutive failures, stop calling for T
  seconds. Send a small number of "probes" before re-opening.
- **Dead-letter queues.** Messages that fail N times go to a separate queue for
  human inspection — better than retrying forever.

## Distributed IDs

When you need globally unique IDs at scale, **Snowflake** is the canonical
answer:

<pre class="diagram">
   ┌───────────┬─────────┬────────────┐
   │ 41-bit ts │ 10-bit  │ 12-bit seq │     64-bit total
   │  (since   │ machine │  (per ms,  │     time-sortable
   │   epoch)  │   id    │  per node) │     no coordination
   └───────────┴─────────┴────────────┘
</pre>

- Generated locally on each node — no central counter, no coordination per ID.
- IDs are **time-sortable** (you can paginate by id and get rough time order).
- Within one ms one node can issue 4,096 IDs; clusters issue millions/sec.
- Watch clock skew between nodes.

Alternatives: UUIDv4 (no ordering, larger, but truly coordination-free); DB
auto-increment (does not survive sharding).

## Bloom filters

A probabilistic data structure that answers "is X in this set?" with **false
positives but no false negatives**. K hash functions mark K bits in a bit-array;
to check, see if all K are set.

**Used in:** rejecting non-existent keys before hitting disk (Cassandra), short
URL collision check, malicious-URL filtering.

The trade-off: tiny memory (~10 bits per element for 1% false positive rate), no
deletion in classic Bloom (use Counting Bloom for that).

## Write-ahead log and change data capture

A **write-ahead log (WAL)** is "log the change before applying it." Every
durable DB does this internally; many architectures expose it externally as a
stream of change events ("Change Data Capture", CDC).

CDC is the secret behind:

- **Search index keeping up with the DB**: a downstream consumer of the CDC
  stream updates Elasticsearch.
- **Cache invalidation that's actually correct**: a consumer hears the WAL and
  drops the cache entry.
- **Event-driven side effects**: send a welcome email when a `user` row is
  inserted, without coupling the user-service to email.

The trade-off: CDC turns "the database" into "the database + a stream
processor" that you also have to operate.

## Geospatial indexing (in one minute)

For Ride Sharing and "nearby things" problems, two common indexes:

- **Geohash.** Encode (lat, lng) into a hierarchical string. Prefix length
  controls precision. Nearby points share a prefix — but two close points may
  be in adjacent cells; you query the cell and its 8 neighbors.
- **Quadtree / S2.** Recursive subdivision of the surface. Better for variable
  density (cities subdivide more than oceans).

Common operation: "find the K nearest available drivers to (lat, lng)" → look
up the cell + neighbors → linear scan within → sort by distance.

## Failure modes worth naming

When an interviewer asks "what happens if X fails?", these are the failure
modes worth recognizing — saying their names earns credit.

| Failure | What it looks like | Mitigation |
|---|---|---|
| **Thundering herd** | Many clients retry on cache miss simultaneously, hammering the DB | Single-flight (one loader per key), jittered TTL |
| **Hot key** | One key receives most traffic | Key sharding (one logical key → N physical keys), local in-process cache, request coalescing |
| **Cascading failure** | Slow downstream slows everything upstream | Circuit breakers, bulkheads, timeouts everywhere |
| **Split brain** | Two leaders elected during a partition | Quorum-based election (Raft/Paxos); fencing tokens |
| **Clock skew** | Two nodes disagree about time; affects TTLs, IDs, ordering | NTP/PTP; logical clocks where ordering matters |
| **Stuck queue** | Consumer is dead; queue grows unbounded | Health-based scaling; DLQ; max queue size with backpressure |

## A model "boxes" architecture for Part II

Most production designs in Part II are some subset of this picture:

<pre class="diagram">
                       ┌─────────┐
                       │   CDN   │
                       └────┬────┘
                            ▼
       ┌──────────┐    ┌────────┐    ┌──────────┐
client─▶│   API GW │ ──▶│  LB    │ ──▶│ App tier │ (stateless, autoscaled)
       └──────────┘    └────────┘    └────┬─────┘
                                          │
              ┌─────────────┬──────────────┼──────────────┬─────────────┐
              ▼             ▼              ▼              ▼             ▼
         ┌────────┐    ┌─────────┐   ┌──────────┐   ┌─────────┐   ┌──────────┐
         │  Auth  │    │  Cache  │   │ Database │   │  Queue  │   │  Search  │
         │        │    │ (Redis) │   │ (sharded)│   │ (Kafka) │   │  (ES)    │
         └────────┘    └─────────┘   └──────────┘   └────┬────┘   └──────────┘
                                                         │
                                                         ▼
                                                  ┌────────────┐
                                                  │  Workers   │
                                                  └────────────┘
</pre>

The variations in Part II are about which pieces matter most and how they
behave under load. Keep this picture in your head — you'll redraw a subset of
it in every chapter.

<div class="revision" markdown="1">

**Revision card — Distributed Toolkit**

- **Scale out the stateless tier; scale up the stateful tier until you can't.**
- **Cache strategy:** cache-aside with invalidate-on-write is the default.
- **Sharding:** hash for even load, range for queries. Use consistent hashing
  to keep resharding cheap.
- **Consistency:** strong for money, eventual for everything that can be late.
- **Messaging:** queue (1→1), pub/sub (1→N copies), log (replayable, partitioned
  — Kafka).
- **Make writes idempotent.** Client-supplied request id + server-side dedup.
- **Retry with jittered exponential back-off; circuit-break; DLQ.**
- **Snowflake** for distributed IDs; **Bloom filters** for quick "is this
  in the set?" checks; **CDC** to keep secondary stores in sync.

</div>
