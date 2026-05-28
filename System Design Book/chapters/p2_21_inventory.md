# Inventory Management at Scale

The repo's `InventoryService` is a clean LLD: thread-safe stock mutations,
low-stock alerts, transaction history. At scale it stops being one process
guarding a `HashMap` and becomes a small distributed system whose job is to
keep stock numbers honest across many warehouses, while a fleet of order
services hammer it. This chapter takes that LLD and grows it into a real
inventory platform.

## Step 1 — Scope and back-of-envelope

### Functional requirements

- Track stock of each `(product, warehouse)` pair.
- **Reserve** stock for an order; **commit** on payment; **release** on
  cancel/timeout.
- **Transfer** stock between warehouses.
- **Low-stock alerts** when on-hand drops below a threshold.
- **Auditable history** of every stock change.

### Non-functional

- **Never oversell.** Inventory is money; double-decrementing the same unit
  has real-world consequences.
- **Read-heavy** for catalog (product availability), write-light but
  contended for hot SKUs.
- **Multi-region** ideally, but always single-source-of-truth per SKU.
- **Eventual consistency** is acceptable on read paths (slightly stale
  "in stock" badge); **strong consistency** is required on the decrement.

### Back-of-envelope

| Quantity | Estimate |
|---|---|
| SKUs | 10M |
| Warehouses | 500 |
| Stock rows | 10M × 5 (avg warehouses per SKU) ≈ **50M rows** |
| Reservation QPS (peak) | 20K /sec |
| Read QPS (PDP / cart) | 500K /sec (cacheable) |
| Updates per second (peak commit/release) | 5K /sec |
| Per-row write storage | small; total a few hundred GB |

The shape: read-mostly catalog, write-contended hot SKUs (the Black Friday
"shoe in size 9" problem), large but not extreme storage.

## Step 2 — High-level design

<pre class="diagram">
                    ┌─────────────────────┐
   Order svc  ────▶ │  Inventory API      │
                    │ (reserve / commit / │
                    │  release / transfer)│
                    └─────┬─────────┬─────┘
                          │         │ read
                          │         ▼
                          │   ┌──────────────┐
                          │   │  Cache       │   (Redis: SKU → on-hand)
                          │   │  read-mostly │
                          │   └──────────────┘
                          │
                          ▼
                ┌──────────────────────┐    CDC stream    ┌──────────────┐
                │  Inventory DB        │ ───────────────▶ │  Kafka       │
                │  (sharded by SKU)    │                  │ stock-events │
                └──────────────────────┘                  └──────┬───────┘
                                                                 │
                              ┌──────────────────────────────────┼──────┐
                              ▼                                  ▼      ▼
                    ┌─────────────────┐               ┌────────────────────┐
                    │ Search index    │               │ Replenishment alert│
                    │ (Elasticsearch) │               │ + analytics         │
                    └─────────────────┘               └────────────────────┘
</pre>

### API contract

```text
POST /inventory/reserve
  Idempotency-Key required
  body: { items: [{ sku, warehouse, qty }] }
  201: { reservationId, expiresAt }
  409: insufficient stock for one or more items

POST /reservations/{id}/commit         (called after payment)
POST /reservations/{id}/release        (called on cancel)

POST /inventory/transfer               { sku, fromWh, toWh, qty }
GET  /inventory/{sku}                  → aggregated availability across whs
```

### Data model

```text
stock_levels
  sku           PK part 1
  warehouse_id  PK part 2
  on_hand       INT     -- physical units
  reserved      INT     -- reserved by open reservations
  available     INT     -- computed: on_hand - reserved (denormalized)
  min_threshold INT
  version       BIGINT  -- optimistic-lock version
  sharded by sku

reservations
  reservation_id  PK
  user_id, order_id
  items           JSONB    -- [{sku, wh, qty}]
  status          (PENDING, COMMITTED, RELEASED, EXPIRED)
  expires_at
  created_at
  sharded by reservation_id

stock_events           (append-only, the audit log)
  event_id, sku, wh, type (RESERVE|COMMIT|RELEASE|RESTOCK|TRANSFER_IN|...),
  qty, ref_id, ts
```

## Step 3 — Deep dive

### 3a — Reserve / commit / release — the right state model

A reservation is a *promise* to remove stock; commit is the actual removal.

```text
       reserve(qty)             commit
   ┌───────────────────────┐  ┌──────────────────────┐
   │ on_hand  -= 0         │  │ on_hand  -= qty      │
   │ reserved += qty       │  │ reserved -= qty      │
   └───────────────────────┘  └──────────────────────┘

       release / expire
   ┌───────────────────────┐
   │ reserved -= qty       │  (on_hand unchanged; the units come back into
   └───────────────────────┘   `available` automatically)
```

`available = on_hand - reserved` is the only quantity the catalog needs to
show. Keeping reserved separately means we never have to "un-decrement" if a
payment fails — we just release the reservation.

### 3b — Atomic decrement without overselling

The single most important operation:

```sql
UPDATE stock_levels
SET reserved = reserved + :qty, version = version + 1
WHERE sku = :sku AND warehouse_id = :wh
  AND (on_hand - reserved) >= :qty
  AND version = :version;       -- optimistic CAS
```

The `AND (on_hand - reserved) >= :qty` is the safety net: the row only
updates if there's enough left. Zero rows updated → reject the reservation.

This works because **each SKU/warehouse row lives on exactly one shard**.
SQL's row-level locking serializes the contenders; the loser sees the
failed CAS and either retries (if another warehouse has stock) or returns
out-of-stock.

For the Redis-front cache, we mirror this with a Lua script that does the
same compare-and-decrement on `available` atomically.

### 3c — Hot-SKU contention

Black-Friday "doorbuster" SKUs get hammered. A single row in InnoDB becomes
a queue of waiters; latency spikes. Two mitigations:

**Logical sharding of one SKU.** For very hot SKUs, split the inventory into
N "buckets":

```text
stock_levels  (sku, wh, bucket, on_hand, reserved)
  PK (sku, wh, bucket)
```

When reserving, the inventory service randomly picks a bucket and CAS-decrements
that one. Contention drops by a factor of N. Total `available` = sum of buckets.
Imbalances are eventually corrected by a background rebalancer.

**Token-bucket-style pre-allocation.** A scaling tier in front of inventory
hands out small "allowances" to order servers (e.g., "you can sell 50 units of
SKU-X without checking back"). Servers spend their allowance and refresh
periodically. Trades exactness for throughput — acceptable in retail because
the buffer is small and we can fall back to true decrement for the last units.

### 3d — Sharding strategy

Shard by `sku`. Consequences:

- All stock rows for a single SKU (across warehouses) live on one shard.
- Reservations span multiple SKUs; a typical cart hits 1–5 shards. We need a
  multi-shard reserve.

**Cross-shard reservations** are the hard part. The usual approach:

1. Issue per-shard CAS decrements in parallel.
2. If *any* fail, **compensate** the ones that succeeded (release them).
3. Surface "out of stock" to the user.

This is essentially the **Saga pattern** — at this scale and short timeframe
the compensation is fast. Trying for two-phase commit across shards is rarely
worth its cost; sagas plus short reservation TTLs handle reality.

### 3e — The read path — making "in stock" fast

Catalog reads (product pages, search results) are 25× the write rate. Don't
hit the DB:

- **Redis cache per `(sku, wh)`** with `available` and a short TTL (a few
  seconds).
- **Invalidation via CDC.** The DB streams change events to Kafka; a cache
  warmer updates Redis on every change. Lag is < 1s.
- **Aggregate views** (PDP shows "in stock at 12 of 200 warehouses near you").
  Computed by a separate service from the same CDC stream and cached.

Showing slightly-stale availability is fine — the binding decision happens at
checkout, where the CAS rejects unfilled orders.

### 3f — Transfers between warehouses

```text
transfer(sku, fromWh, toWh, qty):
   atomically_decrement(fromWh, qty)   -- could fail (no stock)
   atomically_increment(toWh, qty)
   emit StockEvent(TRANSFER)
```

In one shard (same SKU), this is two updates inside one local transaction —
trivial. Across shards (rare in inventory, but possible in some models),
use a saga as above.

### 3g — Replenishment alerts and event consumers

The repo's design raises alerts when stock drops below threshold. Production
shape:

- DB CDC → Kafka topic `stock-events`.
- An **alert consumer** evaluates each event against thresholds; emits a
  `low-stock` event.
- A **replenishment service** ingests `low-stock` and schedules a transfer or
  PO with the supplier.
- Search/feed/analytics all consume from the same `stock-events` topic.

Decoupling like this turns "send alert at low stock" from a synchronous
write-side responsibility into a downstream consumer concern. The inventory
service stays focused on the one job that *must* be right: the decrement.

### 3h — Multi-region

Two patterns are common:

**Region-pinned SKUs.** Each warehouse belongs to a region; the shard for an
SKU's warehouse lives in that region. A US order doesn't talk to the EU DB.
Simplest; works when warehouses are physically regional anyway.

**Active-active with regional masters.** Each region writes its own
warehouses; replicates events to others for visibility only. Cross-region
"availability across the global network" becomes an aggregator view.

We pick **region-pinned** unless we genuinely need cross-region reserves.

## Step 4 — Wrap up

### Bottleneck at 10× scale

10× reservations → 200K/sec peak. With bucket-sharding hot SKUs and CDC-driven
caching for reads, the system scales mostly linearly. The operational pain
shifts to **reservation expiry** — a sweeper must reliably release stuck
reservations even under cluster failure (idempotent sweeper, durable cursor).

### Failure modes

| Failure | Mitigation |
|---|---|
| Inventory shard down | Reservations on those SKUs fail; reads serve from cache (slightly stale) |
| Stuck reservations after consumer crash | Background sweeper releases anything past `expires_at` |
| Saga partial success (one shard reserved, another out) | Compensating release; order moves to "partial" state, user is asked |
| Hot-SKU contention | Bucket-shard the row; or pre-allocation tier in front |
| Lost CDC event | Reconciler periodically diffs cache vs DB |
| Operator over-decrement (manual mistake) | Append-only `stock_events`; can replay state if needed |

### What's out of scope

- **Forecasting / replenishment planning.** A separate ML problem.
- **Returns processing.** Eventually returns become RESTOCK events into our
  topic.
- **Vendor portal.** Different surface, similar event consumer.

### Trade-off summary

| Choice | Take | Pay |
|---|---|---|
| Reserved column + CAS | No overselling; clean state | Reservation TTL + sweeper |
| Bucket-shard hot SKU | Throughput on contended rows | Some skew in per-bucket sums |
| Saga across SKUs | Avoids 2PC; simple primitives | Compensation logic in app |
| CDC-fed read cache | Read scale; slightly-stale OK | Pipeline lag to monitor |
| Region-pinned SKUs | Simple, fast, local | No global rebalancing |

<div class="revision" markdown="1">

**Revision card — Inventory at Scale**

- **`on_hand` vs `reserved`** — keep them separate; `available = on_hand -
  reserved`.
- **Atomic CAS** with version + the `available >= qty` guard prevents
  oversell.
- **Shard by `sku`**; **Saga across SKUs** (no 2PC).
- **Bucket-shard hot SKUs** to break single-row contention.
- **CDC stream of stock changes** drives read cache, alerts, search index.
- **Region-pinned** by default; active-active only when global stock is a
  product feature.

</div>
