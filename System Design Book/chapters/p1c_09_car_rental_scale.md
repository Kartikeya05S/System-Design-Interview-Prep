# Scaling Car Rental to a Fleet Platform

Hertz / Enterprise / Zipcar — thousands of locations, hundreds of thousands
of vehicles, online + counter bookings, one-way rentals, dynamic pricing
tied to demand. The repo's `RentalService` becomes a multi-region platform
with two interesting wrinkles: **vehicle rebalancing** and **availability
projection**.

## What changes

- **~5K locations** globally; **~1M vehicles** in the fleet.
- **Online reservations** ahead of pickup (days/weeks ahead).
- **Counter walk-ins** still happen.
- **One-way rentals create imbalance** between locations.
- **Dynamic pricing** by demand at each location.

## Back-of-envelope

| Quantity | Estimate |
|---|---|
| Reservations / day | 500K |
| Searches / day | 50M (browse fares before booking) |
| Vehicles / location (avg) | 200 |
| Storage | Tractable; small TB |

The scale is *modest* — interesting problems are operational, not
throughput.

## High-level design

<pre class="diagram">
                  ┌──────────────┐
   client ─CDN──▶ │ Catalog API  │  (search, prices — read-heavy, cached)
                  └──────┬───────┘
                          │
                          ▼
                  ┌──────────────────┐
                  │ Reservation API  │
                  └──────┬───────────┘
                         │
                         ▼ atomic claim per location
                  ┌──────────────────┐    CDC    ┌──────────────────┐
                  │ Reservation DB   │ ────────▶ │ Kafka            │
                  │ (sharded by      │           │ reservation-evts │
                  │  location_id)    │           └──────┬───────────┘
                  └──────────────────┘                  │
                                                ┌──────┴──────────────┐
                                                ▼                     ▼
                                       ┌──────────────────┐  ┌──────────────────┐
                                       │ Availability     │  │ Rebalancing      │
                                       │ projection (geo) │  │ planner          │
                                       └──────────────────┘  └──────────────────┘
</pre>

## The interesting problems

### Future-availability search

"Show me a Toyota Camry in Boston for next Wed–Fri." That's not a "right now"
lookup; it's a **calendar query** against all reservations on the matching
vehicles. Two designs:

- **Per-vehicle availability calendar** stored as sorted ranges; a search
  scans the calendar for an open slot. Works for one vehicle; expensive for
  the whole fleet.
- **Per-(location, vehicle-type) bitmap** keyed by half-day buckets. Each
  vehicle of that type contributes its booked slots; the bitmap shows the
  union. Sub-millisecond lookups; reasonable to maintain.

We pick **bitmaps + per-vehicle calendars**: bitmaps for the listing
("yes, 3 cars available"), calendars when the user proceeds to book a
specific car.

### Don't-double-book at scale

Same lesson as Inventory: atomic CAS on `(vehicle_id, time_range)`. The
reservation DB enforces "no overlapping reservations" with a composite
exclusion constraint (PostgreSQL has `EXCLUDE USING gist (...)` for this);
the application retries on conflict.

For online reservations the conflict rate is low (most cars have many open
slots); for short-term car-sharing (Zipcar) hot vehicles see contention.

### One-way rentals and rebalancing

Cars accumulate where customers drop them — usually airports during the
week, downtown on weekends. A **rebalancing planner** reads the reservation
event stream and predicts shortfalls; suggests overnight transports.

This is the same shape as Ride Sharing's surge: an event consumer turns a
stream into routing decisions. The fleet team moves cars; the system tracks
the planned moves as low-priority "internal reservations".

### Counter check-in mid-trip changes

A walk-in customer who upgrades from compact to SUV at the counter: the
system must release the old reservation and acquire a new one atomically.
The same compensating-action pattern (Saga) as Vending's dispense rollback,
applied to two reservations.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Bitmaps for listing + calendars for booking | Fast list + accurate book | Two data structures to keep in sync |
| `EXCLUDE` constraint for overlap | Database guarantees uniqueness | DB-specific (Postgres) |
| Rebalancing planner reads CDC | Asynchronous, no coupling | Slight lag on demand spikes |
| Sagas for upgrades | Atomic two-step | More state to track |

<div class="revision" markdown="1">

**Revision card — Car Rental at scale**

- **Per-type bitmap** for "is there *any* car available" listings;
  **per-vehicle calendar** for the actual booking.
- DB-level **non-overlap constraint** prevents double-booking; app retries
  conflicts.
- **Rebalancing planner** reads CDC events and proposes overnight moves —
  same shape as ride-sharing surge.
- **Upgrades = saga** (release old + acquire new); compensating action on
  any failure.

</div>
