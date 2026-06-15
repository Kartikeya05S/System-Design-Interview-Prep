<div class="title-page">
<div class="title">Inventory Management</div>
<div class="subtitle">A Complete System Design — LLD to Production HLD (E-commerce at Scale)</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

Inventory at scale is the **money-correctness problem of e-commerce**.
A single oversold unit is a customer-service ticket, an angry tweet,
and sometimes a refund processed at a loss. The repo's
`Design Inventory Management System/` already handles the LLD's hardest
part — a thread-safe `InventoryService` with synchronized stock
mutations. This book scales that LLD to a production platform serving
hot SKUs (Black Friday "doorbusters"), cross-warehouse transfers, and
multi-region consistency.

Two ladders:

- **The LLD ladder.** Products, warehouses, stock levels with
  thread-safe mutations, transaction history, low-stock alerts.
- **The HLD ladder.** Sharded SQL with versioned CAS for the
  atomic decrement; bucket-sharded hot SKUs to break single-row
  contention; Redis cache fed by CDC for read scale; sagas for
  cross-SKU reservations.

Alex Xu's 4-step framework for the HLD half; the 6-step LLD
playbook.

# Part I — The Problem

## Chapter 1 — What inventory at scale actually does

The user picks "iPhone 17, 256GB" from a product page. They add to
cart. They check out. **At the moment of checkout**, the system
must:

1. Confirm that unit is still in stock.
2. Reserve it (so two simultaneous checkouts don't both think they
   got the last one).
3. Commit it when payment succeeds.
4. Release it if the user abandons or payment fails.

Multiply by:
- **Millions of SKUs**, each with stock in **hundreds of
  warehouses**.
- **Hot SKUs** during sales: 10,000 customers fighting for 50 units.
- **Transfers** between warehouses to rebalance supply.
- **Reservations spanning multiple SKUs** (a cart with 5 items).
- **Multi-region** infrastructure for global retailers.

The hard parts:
- **Never oversell.** This is the single most important invariant.
- **Hot SKUs** create row-level contention that melts naive DBs.
- **Carts span multiple SKUs**, sometimes on different shards;
  distributed transactions are needed.
- **Read paths must be fast** but can be slightly stale.

### Where inventory lives

```text
                                 reads (cart, PDP)
   user ─▶ catalog API ─▶ ┌──────────────────┐
                          │ Inventory cache  │ Redis: SKU → on-hand
                          │ (read-mostly)    │
                          └──────────────────┘
                                  ▲
                                  │ CDC populates
   writes (reservations, commits) │
                                  │
   order service ─▶ Inventory ─▶ ┌──────────────────┐
                  service        │ Inventory DB      │ sharded by SKU
                                 │ on_hand, reserved │
                                 │ versioned         │
                                 └──────┬───────────┘
                                         │ events
                                         ▼
                                 ┌──────────────────┐
                                 │ Kafka: stock-evts│ → alerts, search,
                                 │                  │   replenishment
                                 └──────────────────┘
```

**Reading the diagram.** Three layers:

- **Read path (top):** Catalog page fetches "is this SKU in
  stock?" from a Redis cache. Slightly stale data is fine for the
  badge; the binding decision happens at checkout.
- **Write path (bottom):** Order service calls inventory service
  to reserve/commit/release. Mutations go to a sharded SQL DB
  with versioned rows for the atomic CAS.
- **CDC stream:** Every stock change emits an event on Kafka,
  feeding the cache, low-stock alerts, search index, and the
  replenishment system.

The asymmetry — fast read of slightly stale data vs strict write
with CAS — is the design's structural choice.

## Chapter 2 — Clarifying requirements (Alex Xu, Step 1)

### Functional requirements

**Must-have**
- Track stock per `(SKU, warehouse)`.
- **Reserve** stock for an order; **commit** on payment;
  **release** on cancel/timeout.
- **Transfer** stock between warehouses.
- **Low-stock alerts** when on-hand drops below threshold.
- **Auditable history** of every stock change.

**Should-have**
- **Multi-SKU reservations** (atomic across a cart).
- **Multi-region** with regional locality.
- **Replenishment** integration (auto-PO when low).

**Out of scope**
- **Forecasting** (separate ML problem).
- **Pricing optimization**.
- **Returns processing** (eventually becomes RESTOCK events).

### Non-functional requirements

| Quality | Target |
|---|---|
| **Never oversell** | Hard requirement |
| **Reservation latency** | p99 < 200 ms |
| **Read latency (PDP/cart)** | p99 < 50 ms |
| **Reservation throughput** | 20K /sec peak |
| **Read QPS** | 500K /sec (cacheable) |
| **Eventual on read** | Slight staleness OK on PDP |
| **Strict on decrement** | The reserve operation itself is CP |
| **Auditability** | Every change traceable |

Two dominant qualities:

> *"This is a money-correct system with strict CP-on-decrement,
> AP-on-read, and bounded hot-SKU contention."*

Memorize: **money-correct, CP-decrement, AP-read,
bounded-contention**.

### Assumptions

1. **Identity is upstream** (order service handles auth).
2. **Payment is a separate service** — we don't process money;
   we just hold/commit/release stock based on its events.
3. **One SKU has stock across many warehouses** but is one logical
   row per `(SKU, warehouse)`.
4. **Reservation TTL** defaults to 15 minutes (standard cart
   timeout).

### Out of scope

| Excluded | Why |
|---|---|
| Forecasting | Separate ML system |
| Returns | RESTOCK events into the same stream |
| Multi-currency pricing | Pricing service handles |
| Warehouse robotics | Different system entirely |

## Chapter 3 — Back-of-envelope estimation

### The first number: SKU × warehouse rows

```text
SKUs            = 10,000,000
warehouses       = 500
SKUs × wh (avg) = ~50,000,000 stock rows (most SKUs are in
                                          ~5 warehouses)
```

**50M stock-level rows.** Manageable on a sharded SQL cluster.

### The second number: reservation QPS

```text
orders / day     = 5,000,000
items / order     = 3 avg
reserve QPS       = 5M × 3 / 86,400 ≈ 175/sec average
peak (Black Friday) → 20,000/sec
```

**20K reservations/sec at peak.**

### The third number: read QPS

```text
PDP views        = 100M / day
cart views        = 50M / day
total reads      ≈ 1.7K / sec average
peak (Black Friday) → 500K / sec (cacheable)
```

**500K reads/sec at peak**, ~99% cache hits.

### The fourth number: hot-SKU contention

```text
PS5 launch: 50,000 customers try to reserve in 1 minute
units available: 500
contention per unit: 100×
```

**100× concurrent contention on a single row.** Naive SQL row
locks queue 100 callers; latency spikes. We must mitigate.

## Chapter 4 — One sentence

> *"We're building an inventory platform: sharded SQL with
> versioned-CAS atomic decrement, bucket-sharded hot SKUs to
> break row contention, CDC-fed Redis cache for read scale,
> saga-based multi-SKU reservations across shards, and Kafka
> event stream feeding alerts, search index, and replenishment."*
