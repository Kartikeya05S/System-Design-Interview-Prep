# Scaling Parking Lot to a Multi-Property Parking SaaS

One synchronized lot becomes ParkWhiz / SpotHero — thousands of properties,
millions of monthly spots, reservations, dynamic pricing, and partner APIs.

## What changes

- **Many properties** (~50K) — each with its own configuration.
- **Reservations**: book a spot before arriving (the new write-heavy path).
- **Real-time availability** shown on a map.
- **Dynamic pricing** based on demand / time / events.
- **Partner integrations** (gates, license-plate readers, payment).

## Back-of-envelope

| Quantity | Estimate |
|---|---|
| Properties | 50K |
| Spots / property (avg) | 200 → **10M spots total** |
| Reservation QPS (peak) | 5K /sec |
| Entry/exit events | 20K /sec across all properties |
| Map view QPS | 100K /sec (cacheable) |

## High-level design

<pre class="diagram">
                              ┌──────────────┐
   client ─▶ CDN ─▶ API LB ─▶ │ Parking API  │
                              └─────┬────────┘
                                    │
                ┌───────────────────┼────────────────────┐
                ▼                   ▼                    ▼
        ┌──────────────┐   ┌────────────────┐   ┌─────────────────┐
        │ Reservation  │   │ Availability   │   │ Pricing engine  │
        │  service     │   │  cache (Redis) │   │  (event-driven) │
        │ (per-property│   │ aggregated     │   └─────────────────┘
        │  partition)  │   └────────────────┘
        └──────┬───────┘
               │
               ▼
        ┌──────────────────────┐    CDC    ┌──────────────────┐
        │ Spots DB (sharded by │ ────────▶ │ Kafka            │
        │  property_id)        │           │ availability-evts│
        └──────────────────────┘           └──────┬───────────┘
                                                  ▼
                                          ┌────────────────┐
                                          │ Map / search   │
                                          │ index (geo)    │
                                          └────────────────┘
</pre>

## The interesting twist: reservations + walk-ups in the same lot

The LLD has only walk-ups — you turn up, we hand you a free spot. SaaS has
two competing demands on the same physical pool:

- **Reservations** are claimed before arrival.
- **Walk-ups** can take any spot not currently reserved.

Two models:

| Model | How | Trade-off |
|---|---|---|
| **Earmarked pool** | Carve out N spots for reservations; rest are walk-up | Wasted capacity if reservations don't show |
| **Floating reservations** | A reservation entitles you to *any* available spot; walk-ups draw from the same pool | More capacity used; harder fairness when full |

Most products use earmarking with **dynamic adjustment**: if reservations
fill up, expand the reserved pool; if walk-up demand is hot, contract it.

The atomic operation is now `claimSpot(propertyId, reservation_or_walkup)`,
shard-local to that property — same lesson as the LLD `synchronized` block,
moved to a per-property database row.

## Geo & map availability

The map view ("show me parking near here") is a **separate read path**:

- Property documents (with lat/lng, current available count) live in an ES
  index keyed by geohash.
- The CDC stream from the spots DB updates the index in near-real-time.
- The map endpoint queries by viewport bounds + filters; CDN caches by
  zoom-level tile keys.

The decrement still hits the SQL row (truth); the map shows a slightly stale
count (it'll catch up in a second).

## Dynamic pricing

A **per-property pricing engine** consumes the same CDC stream and emits a
"current rate" event when something changes (demand spike, event nearby).
The reservation service reads the rate at booking time (snapshot at quote);
walk-ups see the live rate.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Earmarked reservations + dynamic | Predictable for both flows | Tuning the split |
| ES + geohash for map | Sub-100ms map loads | CDC pipeline to operate |
| Per-property shard | Hot venues stay local | Mega-venues need sub-sharding by zone |

<div class="revision" markdown="1">

**Revision card — Parking SaaS**

- **Shard by `property_id`** so each property's contention stays local.
- **Earmark a slice for reservations**; dynamically adjust the split.
- **Geo index (geohash) for map** updated via CDC. Truth lives in SQL.
- **Dynamic pricing engine** reads CDC; rate snapshot at quote time.

</div>
