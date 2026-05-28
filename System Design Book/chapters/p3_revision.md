# Revision & Reference

This part is your night-before-the-interview pass: selection guides,
comparison tables, and the collected revision cards from every chapter.
Read it on its own and the book's whole structure will fall into place.

## Pattern selection guide

When a problem sounds like… reach for…

| Problem shape | Pattern | Repo example |
|---|---|---|
| "Swap algorithm at runtime" | **Strategy** | Rate Limiter, Splitwise, Parking pricing |
| "Different modes have different legal actions" | **State** | ATM, Vending |
| "Tell N listeners when X happens" | **Observer** | Notification, StackOverflow reputation, Car Rental |
| "Pick a concrete type from input" | **Factory** | Notification senders |
| "Construct a thing with many optional parts + invariants" | **Builder** | Snake & Ladder game |
| "Wrap an action as an object" | **Command** | File System commands, ATM transactions |
| "Tree of leaves and branches sharing an API" | **Composite** | In-Memory File System |
| "Pass a request along a chain until handled" | **Chain of Responsibility** | Logging Framework |
| "Hide a tangled subsystem behind one API" | **Facade** | Logger over the chain; RentalService over pricing+observers |
| "Add behavior at runtime without subclassing" | **Decorator** | Stacking rate-limit / metric / auth around a service |
| "Single resource, exactly one of it" | **Singleton** (sparingly) | A real config / metrics registry |
| "Behavior depends on data shape (six pieces, six rules)" | **Polymorphism** | Chess pieces |

## Concurrency cheat-sheet

| If the problem… | Do this |
|---|---|
| Has a read-modify-write on shared state | **Method-level `synchronized`** is the simplest correct answer. |
| Has multiple monitor conditions sharing a lock | **`wait()` inside a `while`, never `if`**. Use **`notifyAll`**, not `notify`. |
| Needs a queue between producers and consumers | Bounded **`BlockingQueue`** (Java's, or the one in Ch 13). |
| Needs an atomic operation in Redis | **Lua script**. Single round trip, atomic on the shard. |
| Needs to avoid double-booking under load | Shard by the contended key so its mutations live on one node; CAS-decrement with a guard (`available >= qty`). |
| Needs to retry across the network | **Idempotency-Key** + jittered exponential back-off + circuit-break. |

## Consistency cheat-sheet

| What you're protecting | Pick |
|---|---|
| Payments, inventory deduction, seat ownership | **Strong** (CP). Refuse the operation; don't oversell. |
| Feeds, search, click counts, recommendations | **Eventual** (AP). Show slightly stale; reconcile asynchronously. |
| A user reading their own writes (profile/settings) | **Read-your-writes** session consistency. |
| Money that must agree across services | **Saga** with compensating actions; no 2PC unless you really need it. |

## Caching cheat-sheet

| Question | Default answer |
|---|---|
| What strategy? | **Cache-aside** with invalidate-on-write. |
| What eviction? | **LRU** (sometimes LFU; W-TinyLFU is the modern champion). |
| How to avoid thundering herd on miss? | Single-flight loader per key, jittered TTL on the miss marker. |
| How to handle hot keys? | Replicate to N shards and pick at random; per-instance LRU on top. |
| Where to place it? | CDN → reverse-proxy → app in-process → Redis → DB. Closer to the user is faster but harder to invalidate. |

## Storage cheat-sheet

| Question | Default answer |
|---|---|
| Default DB shape? | SQL (Postgres / MySQL) until proven otherwise — joins, transactions, mature tooling. |
| When NoSQL? | Massive write rate (Cassandra), simple KV at scale (DynamoDB), document model fits the access pattern (MongoDB). |
| Sharding key? | Hash for even distribution; range for range queries. Use consistent hashing so resharding is cheap. |
| Replication? | Async leader-follower for read scale. Quorum (Raft) for metadata that must agree. |
| Cross-shard transactions? | **Saga with compensations.** Avoid 2PC. |

## Messaging cheat-sheet

| Choice | Use it when |
|---|---|
| **Queue** (SQS / RabbitMQ) | Task offload, one consumer per message |
| **Pub/Sub** | Fan-out: many subscribers each get a copy |
| **Log** (Kafka) | Replayable event stream, partitioned, durable; many consumer groups |
| **In-process EventBus** | Same JVM, small scale, no failure isolation across listeners |

## Concept → design index

Where each concept first appears so you can revise top-down.

| Concept | Chapter(s) |
|---|---|
| **Strategy pattern** | Parking Lot, Splitwise, Rate Limiter, Pricing in Car Rental, Ranking in Search |
| **State pattern** | ATM, Vending Machine, Trip lifecycle in Ride Sharing, Hold lifecycle in Booking |
| **Observer pattern** | Car Rental, StackOverflow reputation, Notification fan-out, Elevator |
| **Chain of Responsibility** | Logging Framework |
| **Composite + Command** | In-Memory File System |
| **Builder** | Snake & Ladder |
| **Polymorphism over conditionals** | Chess |
| **Concurrency: `synchronized`** | Parking Lot, Booking seat-lock, Inventory decrement, Rate Limiter |
| **Concurrency: `wait/notify`** | Thread Pool & Blocking Queue |
| **Async + queues + retries** | Notification System, Ride trip events |
| **CDN / edge cache** | URL Shortener, Q&A, Autocomplete, Booking |
| **Cache-aside** | URL Shortener, Inventory, Booking |
| **Sharding (hash)** | URL Shortener, Pub/Sub, Inventory, Q&A |
| **Sharding (range, by prefix)** | Search Autocomplete |
| **Consistent hashing** | URL Shortener, Pub/Sub |
| **Replication + leader-follower** | Pub/Sub (ISR), Q&A, Inventory |
| **Snowflake IDs** | URL Shortener, Ride Sharing |
| **Bloom filters** | URL Shortener |
| **CDC / write-ahead log** | Inventory, Q&A, Search Engine |
| **Geospatial index (geohash)** | Ride Sharing |
| **Inverted index** | Search Engine, Autocomplete (trie variant) |
| **Saga with compensations** | Inventory cross-shard reserves; Vending dispense rollback (local version) |
| **Idempotency keys** | URL Shortener, Notification, Inventory, Booking |
| **Rate limiting (token bucket)** | Rate Limiter, abuse mitigation in Q&A |
| **Distributed locks** | Booking seat-lock (Redis Lua), Inventory CAS |
| **Hot-key mitigation** | Inventory (bucket sharding), Booking (per-show queue), Autocomplete |
| **CAP / consistency-availability** | Booking (CP), Q&A (AP), Inventory (CP on decrement, AP on reads) |

## Comparison tables

### Caching strategies

| Strategy | Reads | Writes | Risk |
|---|---|---|---|
| Cache-aside | On miss, app loads and populates | App writes DB and invalidates cache | Stale until next read after write |
| Write-through | Cache always fresh | Cache writes DB synchronously | Slower writes |
| Write-behind | Cache always fresh | Cache flushes to DB async | Data loss if cache fails |
| Read-through | Library handles miss | DB write through cache | Same as cache-aside, hidden |

### Database choices by access pattern

| Pattern | Pick |
|---|---|
| Relational, joins, transactions | Postgres / MySQL |
| High-write time-series | Cassandra, InfluxDB |
| Document, schema fluid | MongoDB |
| Tiny KV, ultra-low-latency | Redis, DynamoDB |
| Search / full-text | Elasticsearch / Solr / Vespa |
| Graph traversal | Neo4j, JanusGraph |
| Append-only event log | Kafka |

### Rate-limiting algorithms

| Algorithm | Memory | Burst | Boundary accuracy | Pick when |
|---|---|---|---|---|
| Fixed window | O(1) | Allows 2× at edges | Low | You don't care |
| Sliding window log | O(req) | Exact | High | Niche |
| Sliding window counter | O(1) | Smooth | Medium | Good fallback |
| **Token bucket** | O(1) | Smooth, bursts allowed | High | **Default** |

### Messaging primitives

| Primitive | Semantics | Pick when |
|---|---|---|
| Queue | One producer → one consumer per message | Task offload |
| Pub/Sub | One producer → N independent subscribers | Fan-out |
| Log (Kafka) | Partitioned, durable, replayable | Event sourcing, multiple consumer groups |

## Collected revision cards

For night-before-the-interview review. Each chapter's revision card, in order.

### Foundations

**The LLD Playbook.** Six steps: scope → nouns → behaviors → pattern → API →
hard part. One pattern per design. Smallest correct lock. `wait()` in `while`.
Top smells: `Object[]` returns, god classes, primitive obsession,
inheritance-for-reuse, public mutability.

**The HLD Playbook.** Four steps: scope + envelope → high-level design →
deep dive → wrap-up. Always compute read QPS, write QPS, storage/year. Name
the two dominant qualities in one sentence. Deep-dive on one hard part:
caching, sharding, or consistency. CP for money; AP for feeds.

**Patterns Toolkit.** Default to plain OOP. Patterns earn their keep when
they name a *recurring* source of change. One signature pattern per design.
Top map: algorithms → Strategy; modes → State; events → Observer; chain →
CoR; tree → Composite; action-as-value → Command.

**Distributed Toolkit.** Scale out the stateless tier; scale up the stateful
tier until you can't. Cache-aside + invalidate-on-write. Shard by hash for
even load, range for queries. CP for money, AP for feeds. Idempotency keys.
Snowflake IDs. Bloom filters for "definitely-not-in-set". CDC keeps secondary
stores honest.

### Part I — LLD Masterclass

**Snake & Ladder.** Builder for the multi-part game setup. `Board.getFinalPosition`
absorbs snake/ladder mapping. Extensions are new `BoardEntity` subtypes.

**Parking Lot.** Whole `find-and-claim` is one critical section. `synchronized` on
`parkVehicle`. Strategy for pricing.

**Vending Machine.** Small state machine; PaymentStrategy for tender. Change-
making is the algorithm. Compensating refund on dispense failure = local Saga.

**ATM.** State pattern is the whole point. Each state implements every action but
only the legal ones do something. PIN lockout lives in `HasCardState`. Transactions
remain a separate polymorphism (Command-ish).

**LRU Cache.** HashMap + DLL = O(1) get/put/evict. Map points at DLL node so we
can move it in O(1). Method-level `synchronized`. LFU is the natural follow-up.

**In-Memory File System.** Composite (file/directory) + Command (shell verbs) +
Strategy (`ls` formatting). `resolve` walks `.`/`..`/abs/rel; `ParentRef` removes
the `Object[]` smell. Commands return strings (testable).

**Logging Framework.** CoR routes by level; Strategy (Appender) decides where.
Each link carries its own appender, so ERROR can go to a file while INFO hits the
console. Threshold filter on the facade drops noise.

**Splitwise.** Strategy for split kinds (Equal/Exact/Percent) each validates its
own inputs. Balances stored symmetrically (`balances[a][b]` and `balances[b][a]`).
Settle-up = a debt in the opposite direction.

**Car Rental.** Strategy (pricing) + Observer (events) on different axes.
`synchronized makeReservation` for no double-booking. One-way rentals move the
vehicle to the return location. Don't shadow `Object.notifyAll`.

**Task Management.** Composition over patterns. Service exposes intent verbs.
Per-board lock for multi-step ops (e.g., `moveTask`); optimistic concurrency for
real UX. Filters with streams; indexes when scale demands.

**Chess.** Polymorphism over conditionals — each piece owns its `canMove`.
Board owns shared geometry (`isPathClear`). Validation layered: bounds,
ownership, piece geometry. Pawn's special cases live in `Pawn`.

**Elevator.** Thread per elevator; up/down priority queues for LOOK. Dispatcher
= pluggable scoring (Strategy in disguise). Enqueue SOURCE and DESTINATION on
each request.

**Thread Pool & Blocking Queue.** One intrinsic monitor; `wait` in `while`;
`notifyAll`. Bounded queue = back-pressure. A throwing task must not kill its
worker. Shutdown drains then interrupts.

### Part II — HLD / Production

**Rate Limiter.** Default = token bucket. Atomic check-and-update via Redis Lua.
Shard by `clientId`. Fail open with local fallback bucket. Per-region quota
multi-region.

**URL Shortener.** 100:1 read:write. Pool-based base62 ID gen. CDN + cache-aside.
Hash-shard `short_code`. Click events on a side path (Kafka), never on the
critical redirect.

**Notification.** Async by default. Topic per channel. At-least-once + worker-side
dedup. Preferences in the worker. Multiple providers + circuit-breaking router.
Two priority lanes (txn, bulk).

**Autocomplete.** Trie with **top-K precomputed per node** — query is O(prefix).
Two pipelines: slow batch build + fast cached read. Range-shard by first
character. CDN absorbs ~90%.

**Pub/Sub (Kafka).** Topic = partitions of an append-only log. Order is
per-partition. Replication factor 3 + `acks=all` + `min.insync.replicas=2`.
Consumer groups share partitions; offsets in a topic. Sequential disk + page
cache + zero-copy = throughput.

**Search Engine.** Inverted index → postings list per term, sorted by docId.
BM25 by default. Shard by document; scatter-gather. Immutable segments + merges.
Cursor pagination, not offset.

**Q&A Platform.** Read-heavy, eventually consistent. Page render cache by
`(question_id, version)`. Votes idempotent per `(user, post)`; vote_count
denormalized + async-updated. Reputation derived from a Kafka event log.

**Inventory.** `on_hand` vs `reserved`. Atomic CAS with `available >= qty` guard.
Shard by SKU. Saga across SKUs (no 2PC). Bucket-shard hot SKUs. CDC drives read
cache + alerts + search.

**Ride Sharing.** Geohash cells in Redis; look up cell + 8 neighbors. Per-region
clusters. Atomic CAS on driver status. Trip state with `version`-based optimistic
locking; events on Kafka. Push updates via WebSocket gateway.

**Booking.** State machine: AVAILABLE → HELD → BOOKED (with TTL). Shard by
`show_id` so all seats for one show live on one shard; Lua script locks them
atomically. CP for seats. Hold + webhook-driven confirm for crash-safe payment.
Flash sales → per-show queues.

## Finishing thoughts

Patterns and primitives sound short when listed; the way to internalize them is
not to memorize, but to **re-derive**. Pick a chapter. Close the book. Sketch
its diagram from scratch. Write its API on a page. Where you stumble is where
the chapter still has work to teach you.

The interview that goes well is rarely the one where you've memorized the most
acronyms. It's the one where you can say, calmly, "the hard part of this
problem is X, here's the smallest design that handles X, and here's where it
breaks at the next order of magnitude" — and the rest is just talking.
