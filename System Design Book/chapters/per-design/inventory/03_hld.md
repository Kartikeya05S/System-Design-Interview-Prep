# Part III — High-Level Design

The LLD's synchronized service is one process. Production has
millions of SKUs across hundreds of warehouses, hot-SKU
contention, multi-shard reservations, and a CDC stream feeding
everything downstream.

Alex Xu's four steps.

## Chapter 11 — Step 1 recap

From Part I:
- 50M stock rows; 20K reservations/sec peak; 500K reads/sec.
- Never oversell; hot SKUs see 100× row contention.
- Multi-SKU reservations span shards.
- Read paths slightly stale OK.

Dominant qualities: **money-correct, CP-decrement, AP-read,
bounded-contention**.

## Chapter 12 — Step 2: propose the design

### 12.1 The architecture

<pre class="diagram">
                              READ PATH (PDP, cart)
                              ─────────────────────
   user ─▶ Catalog API ─▶ ┌──────────────────────┐
                          │ Inventory cache       │   Redis: SKU → on-hand
                          │ (CDC-refreshed)       │   short TTL
                          └──────────────────────┘
                                    ▲
                                    │ refresh via CDC
                                    │
                              WRITE PATH (reserve, commit, release)
                              ─────────────────────────────────────
   Order service ─▶ Inventory API ─┐
                                    │
                                    ▼
                          ┌──────────────────────┐
                          │ Inventory service    │
                          │ (orchestrates the   │
                          │  reserve flow)       │
                          └──────────┬───────────┘
                                     │ CAS UPDATE
                                     ▼
                          ┌──────────────────────┐
                          │ Inventory DB         │    sharded by SKU
                          │  on_hand, reserved   │    versioned rows
                          │  (Postgres / Aurora) │
                          └─────────┬────────────┘
                                    │ CDC
                                    ▼
                          ┌──────────────────────┐
                          │ Kafka: stock-events  │
                          └─────────┬────────────┘
                                    │
                  ┌─────────────────┼──────────────────┐
                  ▼                 ▼                  ▼
            Cache updater    Alert worker       Replenishment +
            (refresh Redis)  (low stock)        Search index +
                                                Analytics
</pre>

**Reading the diagram.** Two distinct paths:

**Read path (top):** Catalog → Redis cache. Cache is **CDC-fed**
from DB changes. Slightly stale OK for "in stock" badges.

**Write path (bottom):** Order service → Inventory service →
sharded SQL with versioned CAS. CDC emits to Kafka, which fans
out to: cache updater, alert worker, replenishment, search,
analytics.

The asymmetry — **fast eventual reads, strict CP writes** — is
the design's choice.

### 12.2 API contract

```text
POST /v1/inventory/reserve              (order service calls this)
  Idempotency-Key: <required>
  body: { items: [{sku, warehouse, qty}, ...] }
  → 201 { reservationId, expiresAt }
  → 409 { error: "INSUFFICIENT_STOCK", failedItems: [...] }

POST /v1/reservations/{id}/commit       (after payment)
  → 200 { committedAt }

POST /v1/reservations/{id}/release      (cancel / failure)
  → 200

POST /v1/inventory/transfer
  body: { sku, fromWarehouse, toWarehouse, qty }

GET /v1/inventory/{sku}                  (aggregate availability)
  → { sku, totalAvailable, byWarehouse: [...] }
```

**Reservations are explicit objects** — not just decremented and
forgotten. This lets us safely release if payment fails.

### 12.3 Data model

```text
stock_levels                              (sharded by sku)
  sku                  PK part 1
  warehouse_id         PK part 2
  on_hand              INT                ← physical units
  reserved             INT                ← reserved by open reservations
  available            INT (computed)     = on_hand - reserved (denorm)
  min_threshold        INT
  version              BIGINT             ← optimistic-lock version
  updated_at           TIMESTAMP

reservations                              (sharded by reservation_id)
  reservation_id       PK
  order_id, user_id
  items                JSONB              [{sku, warehouse, qty}]
  status               (PENDING/COMMITTED/RELEASED/EXPIRED)
  expires_at           TIMESTAMP

stock_events                              (Kafka topic + append-only DB)
  event_id, sku, warehouse_id,
  type (RESERVE/COMMIT/RELEASE/RESTOCK/TRANSFER_IN/OUT/...),
  qty, ref_id, ts

idempotency_cache                         (Redis, TTL 24h)
  key: idem:{key} → reservation_id
```

**Three storage decisions:**

1. **`reserved` is a separate column from `on_hand`.** A reservation
   bumps `reserved`; a commit bumps `on_hand` down and `reserved`
   down; a release bumps `reserved` down. The `available` column
   is just `on_hand - reserved`. Clean state machine.

2. **`version` for optimistic locking.** Every write increments it;
   CAS reads check it.

3. **Sharded by SKU.** All updates for one SKU on one shard; the
   atomic CAS is local to the shard.

## Chapter 13 — Step 3: Deep dive — atomic decrement

The core operation:

```sql
UPDATE stock_levels
   SET reserved = reserved + :qty,
       available = on_hand - (reserved + :qty),
       version = version + 1
 WHERE sku = :sku
   AND warehouse_id = :wh
   AND version = :expected_version
   AND on_hand - reserved >= :qty;        -- the safety net
```

**Two guards:**
1. `version = :expected_version` — optimistic concurrency.
2. `on_hand - reserved >= :qty` — the actual safety check.

**Zero rows updated** → either someone else won the race
(version mismatch) OR there isn't enough stock. The caller
distinguishes by re-reading.

The retry loop:

```python
def reserve(sku, warehouse, qty):
    for attempt in range(3):
        row = db.query("SELECT on_hand, reserved, version FROM stock_levels "
                       "WHERE sku=? AND warehouse_id=?", sku, warehouse)
        if row.on_hand - row.reserved < qty:
            raise InsufficientStock
        affected = db.execute(UPDATE_SQL, qty, row.version)
        if affected == 1:
            return                              # success
        # version mismatch — retry
    raise ConcurrencyExceeded
```

Bounded retry; typically succeeds on attempt 1 or 2.

## Chapter 14 — Step 3: Deep dive — hot-SKU contention

A flash-sale SKU sees 100× contention on one row. Sequential CAS
fails 99 times for every success. The retry loop becomes the
bottleneck.

### 14.1 Bucket-sharding the hot row

```text
Before: one row per (sku, warehouse).
        100 callers all retry the same row.

After: N "bucket" rows per (sku, warehouse), say N=10.
       Each caller picks a random bucket.
       Decrement on bucket → contention drops 10×.

  (sku=PS5, warehouse=W1, bucket=0, on_hand=50, reserved=12, ...)
  (sku=PS5, warehouse=W1, bucket=1, on_hand=50, reserved=8,  ...)
  ...

Aggregate query: SUM(on_hand - reserved) GROUP BY sku, warehouse.
```

**The trade-off:**
- **+**: Contention drops by 10× (or whatever N is).
- **-**: Bucket imbalance — one bucket might empty while others
  have stock. Need a **bucket rebalancer** background job.

**When to enable:** only for SKUs where contention is real.
Most SKUs have one row (no buckets).

### 14.2 Per-shard rate-limiting

For extreme cases, **pre-allocate** stock to "shards" at the app
tier: each app pod gets a batch of, say, 5 units; spends them
locally before going back to the DB. Trades exactness for
throughput; the system can briefly overcount by a small amount.

For most products this is overkill; the bucket-sharding above
handles 99% of cases.

## Chapter 15 — Step 3: Deep dive — multi-SKU reservations

A cart has 5 items. The reservation must succeed for **all 5**
or **none** — partial reservations leave inventory in a confused
state.

### 15.1 The Saga approach

Two-phase commit across shards is expensive. The **Saga pattern**
is the standard answer:

```text
1. For each item in the cart (potentially on different shards):
   a. Try to reserve it on its shard.
   b. If success → record the reservation_id locally.
2. If all succeed → commit the cart reservation.
3. If any fail → run compensating actions on the successful ones
   (release them).
```

**Implementation:**

```python
def reserve_cart(items):
    successful = []
    for item in items:
        try:
            r = reserve_one(item.sku, item.warehouse, item.qty)
            successful.append(r)
        except InsufficientStock:
            # Compensate everything we did so far.
            for s in successful:
                release(s)
            raise CartInsufficientStock(item.sku)
    return successful
```

**The compensating actions** are fast (each is a single CAS
release on its shard). The user sees a clean 409 with the failed
item identified.

### 15.2 Why not 2PC?

Two-phase commit (prepare + commit) holds row locks across
network round trips. At 20K reservations/sec, this would
serialize the system. Sagas are eventually consistent but
**much faster** and **failure-tolerant**.

## Chapter 16 — Step 3: Deep dive — read path (CDC-fed cache)

The PDP / cart pages need fast reads. We use Redis as a cache,
fed by CDC from the DB.

### 16.1 The pipeline

```text
DB write → CDC stream (Debezium / native logical replication)
              ↓
           Kafka: stock-events
              ↓
           Cache updater (consumer)
              ↓
           Redis: invalidate or update
```

**Why CDC, not write-through?**

- **Write-through** would synchronously update Redis from the
  service. Adds latency to writes; can drift if Redis fails.
- **CDC** updates Redis asynchronously from the DB's commit log.
  Writes don't wait for Redis; Redis catches up within ~1 second.

For inventory specifically: writes are CP (we don't risk
oversell); reads are AP (slight staleness is fine). CDC fits
perfectly.

### 16.2 The cache key strategy

```text
key:   inv:{sku}                          → JSON summary across warehouses
                                            (total_available, by_warehouse)
TTL:   60 seconds (safety net for missed CDC events)

key:   inv:{sku}:{warehouse}              → just that warehouse's stock
TTL:   60 seconds
```

CDC updates both keys on every change. The TTL is a safety net —
even if a CDC event is lost, the cache self-heals within 60s.

### 16.3 Negative caching

A SKU truly out of stock should show "out of stock" instantly. The
cache holds the zero value:

```text
inv:PS5 → { total_available: 0, by_warehouse: [...] }
```

Negative cache entries have **longer TTL** (5 min) because they're
unlikely to change rapidly.

## Chapter 17 — Step 3: Deep dive — replenishment + alerts

The stock-events Kafka stream drives downstream systems:

### 17.1 Alert worker

```text
consumer: alert-worker
  on event RESERVE/COMMIT:
     if event.new_available < threshold(sku, warehouse):
        if no open alert exists:
           create_alert(sku, warehouse, current_qty, threshold)
```

Same logic as the LLD's `checkAndCreateAlert`, but as a Kafka
consumer at scale.

### 17.2 Replenishment

```text
consumer: replenishment-worker
  on event RESERVE/COMMIT:
     if event.new_available < replenish_threshold(sku, warehouse):
        emit replenish_request(sku, warehouse, suggested_qty)
```

The replenishment service then decides:
- Transfer from another warehouse?
- Place a PO with the supplier?
- Schedule a delivery?

This is **decoupled** from the inventory service — Kafka is the
event boundary.

### 17.3 Search index

```text
consumer: search-index-updater
  on stock change:
     update Elasticsearch document for that SKU
       (e.g., update the "in stock" facet)
```

The search index doesn't need real-time updates — eventually
consistent is fine for product search.

## Chapter 18 — Step 3: Deep dive — multi-region

Two patterns:

### 18.1 Region-pinned warehouses

Each warehouse belongs to a region. The shard for `(sku, wh)`
lives in `wh`'s region. A US order's reservation never touches
EU DBs.

| Pros | Cons |
|---|---|
| Simple; low cross-region latency | Hard to do cross-region inventory |

This is the default for most retailers. Customers see "ships from
US warehouse only" if they're in the US.

### 18.2 Active-active with regional masters

Each region has its own copy of the global SKU catalog and
inventory; CDC stream replicates events across regions for
visibility. **Each region writes its own warehouses' stock**
exclusively; replication is read-only.

For "show me inventory across the world," the system **aggregates
from per-region caches**. Eventually consistent at the global
level; strictly consistent per region.

## Chapter 19 — Step 4: Wrap up

### 19.1 At 10× scale

10× = 200K reservations/sec. More shards, more cache nodes; same
shape. Bucket-sharding becomes the norm, not the exception.

### 19.2 At 100× scale

100× pushes against operational limits. Per-SKU pre-allocation
becomes routine; cross-region inventory becomes a real product
challenge.

### 19.3 Failure modes

| Failure | Mitigation |
|---|---|
| Shard primary down | Replica promotion (~30s); reservations on affected SKUs fail briefly |
| CDC pipeline lag | Cache becomes stale; safety-net TTL kicks in |
| Saga partial failure | Compensating releases; cart 409s cleanly |
| Hot-SKU contention | Bucket-shard; rate-limit per pod if needed |
| Reservation expired but commit comes | Idempotent commit checks status; logs the discrepancy |
| Bucket imbalance | Rebalancer background job |
| Lost commit | Reservation auto-expires; user retries |

### 19.4 What's out of scope

- **Forecasting / replenishment planning.**
- **Returns processing** (RESTOCK events flow back).
- **Vendor portal.**
- **Pricing optimization.**

### 19.5 Trade-off summary

| Choice | Take | Pay |
|---|---|---|
| Sharded SQL + versioned CAS | Atomic decrement; recoverable | Hot rows contend |
| Bucket-shard hot SKUs | Throughput on contended rows | Some skew + rebalancer |
| Saga for multi-SKU | No 2PC; simple primitives | Compensation logic |
| CDC-fed Redis cache | Read scale; write decoupled | 1s eventual on reads |
| Kafka stock-events | Decoupled downstream | Pipeline to monitor |
| Reservation expiry + sweeper | Stuck reservations can't linger | Sweeper to operate |
| Region-pinned by default | Simple, fast, local | No global stock view by default |
