# Part IV — Operations

## Chapter 20 — Failure modes in detail

### 20.1 Shard primary failover

**Scenario.** A SQL shard primary fails during Black Friday peak.

**Detection.** Health check on primary.

**Mitigation:**
1. **Replica promotion** in ~30s.
2. **Reservations on affected SKUs fail** with retryable error.
3. **Reads continue** from other replicas (eventually consistent).
4. **Order service retries** the reservation; user sees no impact.

**Worst case.** 30 seconds of failed reservations on affected
SKUs. Acceptable; the order is retried.

### 20.2 CDC pipeline backlog

**Scenario.** A spike in updates overwhelms the CDC pipeline. Cache
falls 5 minutes behind DB.

**Detection.** CDC lag alarm.

**Mitigation:**
1. **Cache TTL** (60s) is the safety net — entries auto-refresh.
2. **Scale up CDC consumers**.
3. **Customer impact**: PDP shows slightly-stale "in stock" badges.
   Reservation at checkout is still strict (DB is the truth).

### 20.3 Stuck reservations

**Scenario.** Order service crashes between reserving and
committing. Reservations linger.

**Detection.** Reservations past `expires_at` count metric.

**Mitigation:**
1. **Sweeper job** runs every minute: for each expired PENDING
   reservation, release the stock back.
2. **Order service**, on restart, re-fetches its in-flight orders
   and decides per order.

The sweeper is the safety net for any reservation that gets
stuck.

### 20.4 Saga compensation failure

**Scenario.** A cart with 5 items: 4 reserve successfully; the
5th fails. We try to release the 4; the network glitches on one
release call.

**Detection.** Compensation failure logged.

**Mitigation:**
1. **Retry queue** for compensation actions.
2. **Eventual sweeper** picks up reservations not committed within
   their TTL.
3. **No data corruption**: worst case, stock is briefly held but
   eventually released.

## Chapter 21 — Monitoring

### 21.1 Golden signals

| Signal | Threshold |
|---|---|
| Reservation p99 latency | < 200 ms |
| Reservation failure rate | < 1% |
| Cache hit rate | > 95% |
| CDC lag | < 30 s |
| Stuck reservation count | < 100 |
| Per-shard CPU | < 70% |

### 21.2 Per-SKU metrics

| Metric | Why |
|---|---|
| Reservation rate per SKU | Detect viral SKUs |
| Contention rate per SKU | When to bucket-shard |
| Available-vs-on-hand ratio | Hold-time issue if low |
| Bucket imbalance | Rebalancer health |

## Chapter 22 — Capacity planning

### 22.1 Scale drivers

| Component | Driver | When to scale |
|---|---|---|
| Inventory API | Reservation QPS | CPU > 60% |
| Inventory DB shards | Storage + write rate | Storage > 60% per shard |
| Redis cache | Hot SKUs read rate | Memory > 70% |
| CDC consumers | Update volume | Lag > 30 s |
| Sweeper | Reservation TTL volume | Backlog rising |

### 22.2 Cost

At 5M orders/day, 20K peak reservations/sec:

| Component | $/month |
|---|---|
| Inventory DB (sharded SQL, 20 shards) | ~$60K |
| Redis cache cluster | ~$20K |
| Inventory API pods | ~$15K |
| Kafka cluster | ~$15K |
| CDC + consumers | ~$10K |
| **Total** | **~$120K/month** |

Per-order cost: **~$0.0008** in infrastructure.

# Part V — Comparison and Revision

## Chapter 23 — How real systems are built

### 23.1 Amazon

The reference at scale:
- **Per-fulfillment-center inventory**.
- **Eventually consistent global view**; strict local
  decrement.
- **Anticipatory shipping** — they sometimes pre-ship to a region
  based on forecast.
- **Reservation lifecycle** with TTLs.

### 23.2 Shopify

- **Multi-tenant**, with per-merchant isolation.
- **Inventory levels per location** (similar to our warehouses).
- **Soft / hard reservations** with admin controls.

### 23.3 Stripe (for digital goods inventory)

- **Atomic decrement via Stripe-managed limits**.
- **Idempotency keys** are universal.

### 23.4 What the patterns reveal

- **Atomic decrement with CAS** is universal.
- **Eventual reads, strict writes** is universal.
- **Reservation TTL + sweeper** is universal.
- **Hot-item contention** is solved differently per scale
  (bucket-sharding, pre-allocation, dedicated SKU shards).

## Chapter 24 — Interview cheat sheet

### Minutes 0–5: clarify
- "Reserve, commit, release. Never oversell. Multi-warehouse.
  Multi-SKU carts."
- "CP on decrement; AP on reads."
- "Scale: 20K reservations/sec, 500K reads/sec, 100× hot-SKU
  contention."

### Minutes 5–10: back-of-envelope
- "50M stock rows; sharded SQL handles a decade."
- "Cache absorbs 99% of read traffic."

### Minutes 10–25: high-level design
- Draw: order → inventory service → sharded SQL.
- Draw: CDC → Redis cache → catalog.
- Reserve/commit/release lifecycle.

### Minutes 25–40: deep dives
- **Versioned CAS with `available >= qty` guard.**
- **Bucket-sharding hot SKUs** for contention.
- **Saga across SKUs** for multi-item carts.
- **CDC-fed cache** for read scale.
- **Reservation TTL + sweeper** for stuck holds.

### Minutes 40–45: wrap up
- 10× scale → more shards, bucket-shard more SKUs.
- 100× scale → per-SKU dedicated infra for hot items.
- Failures: shard down → replica; CDC lag → TTL safety net;
  saga partial → compensating releases.
- Out of scope: forecasting, returns, pricing.

### What earns "great" vs "good"
- **Naming the `available = on_hand - reserved` formula**.
- **Versioned CAS** with both version and quantity guards.
- **Bucket-sharding** for hot SKUs.
- **Saga over 2PC** for multi-shard reservations.
- **CDC-fed cache** instead of write-through.

## Chapter 25 — Revision card

<div class="revision" markdown="1">

**Revision card — Inventory Management**

**Three numbers**
- 20K reservations/sec peak; 500K reads/sec peak (cacheable).
- 50M stock rows across 10M SKUs × ~5 warehouses each.
- 100× row contention on hot SKUs during flash sales.

**LLD**
- 5 entities: Product, Warehouse, StockLevel, InventoryTransaction,
  InventoryAlert.
- `synchronized removeStock` for atomic decrement.
- **Volatile fields** for cross-thread reads.
- **Append-only audit log** in `InventoryTransaction`.

**HLD architecture**
- **Sharded SQL** by SKU; versioned rows for optimistic CAS.
- **`available = on_hand - reserved`** — keep them separate.
- **Atomic CAS** with both `version` and `on_hand - reserved >= qty`
  guards.
- **Bucket-shard hot SKUs** for contention.
- **Saga for multi-SKU reservations** across shards.
- **CDC stream** to Redis cache (read path) and downstream
  consumers (alerts, replenishment, search).
- **Reservation TTL + sweeper** for stuck holds.

**Failure modes**
- Shard down → replica; brief failed reservations.
- CDC lag → TTL safety net on cache.
- Hot SKU → bucket-shard.
- Stuck reservations → sweeper.

**Trade-off summary**
1. Sharded SQL + CAS → atomic, recoverable.
2. `on_hand` + `reserved` columns → clean state machine.
3. Bucket-shard hot SKUs → break row contention.
4. Saga over 2PC → fast, eventually consistent.
5. CDC-fed cache → fast reads, decoupled writes.
6. Region-pinned default → simple, local.

</div>

## Chapter 26 — Elevator pitch

> *"Sharded SQL by SKU; each stock row has separate `on_hand`
> and `reserved` columns with a `version` for optimistic
> concurrency. Reserve is an atomic UPDATE with both `version`
> and `on_hand - reserved >= qty` guards. Hot SKUs get
> bucket-sharded into multiple rows to break row contention.
> Multi-SKU carts use a saga across shards with compensating
> releases on partial failure. CDC streams updates to a Redis
> cache for fast reads (PDP, cart) and to Kafka for downstream
> alert/replenishment/search consumers. Reservations have a 15-min
> TTL with a sweeper that releases stuck ones."*

Recite that — the design is covered.
