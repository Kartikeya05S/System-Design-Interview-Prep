# Ride Sharing Service

A ride-sharing app — Uber, Ola, Lyft — is two distributed-systems problems
braided together: **proximity search** ("find drivers near a pickup point")
and **a long-running stateful workflow** (the trip lifecycle). The repo's
`RideService` captures the LLD: a synchronized matcher with strategy plug-
points. This chapter scales it to a service that matches millions of riders
to nearby drivers in real time.

## Step 1 — Scope and back-of-envelope

### Functional requirements

- Riders **request a ride** (pickup, destination, vehicle type).
- The system **matches** the rider to a nearby available driver.
- Driver **accepts/declines**; on accept, trip becomes `ASSIGNED`.
- **Trip lifecycle**: `REQUESTED → ASSIGNED → IN_PROGRESS → COMPLETED`
  (or `CANCELLED`).
- Drivers stream their **location** every few seconds.
- **Fare** is computed at trip end (distance + time + surge).

### Non-functional

- **Match latency** < 5 seconds (target: 2 seconds median).
- **Location updates** at huge scale — every driver pings every 4 seconds.
- **No double-booking** — the same driver must not be assigned to two trips.
- **High availability** for rider-facing operations.
- **Mostly-AP** for location data; **CP** for trip state mutations.

### Back-of-envelope

| Quantity | Estimate |
|---|---|
| Active drivers (peak) | 5M globally, ~500K per major region |
| Active riders | 10M, peak request rate ~50K/sec |
| Driver location pings | 5M × every 4s = **1.25M /sec writes** |
| Match requests | 50K/sec peak |
| Avg trip length | 20 min |
| Trip records / day | ~10M global |
| Storage per trip | ~2 KB → ~20 GB/day; 7 PB over 10 years (with location traces) |

Two numbers dominate: **1.25M location-pings/sec** and **50K match/sec**.
The first wants a special-purpose store; the second wants a fast index over
"who's near here right now."

## Step 2 — High-level design

<pre class="diagram">
                        location pings (every 4s)
   driver app ──────────────────────────────┐
                                             ▼
   ┌──────────────┐    ┌──────────────────────────┐
   │  Rider app   │    │ Location ingest gateway  │
   └──────┬───────┘    └──────────┬───────────────┘
          │                       │
          │ request ride          │ writes
          ▼                       ▼
   ┌──────────────┐       ┌──────────────────┐
   │ Matching svc │ ◀──── │ Geo index (per   │
   │  (stateless) │ query │ region, sharded) │
   └──────┬───────┘       └──────────────────┘
          │ assign
          ▼
   ┌──────────────┐    ┌──────────┐    ┌──────────────┐
   │ Trip service │───▶│ Kafka    │───▶│ Audit / Fare │
   │  (state)     │    │ events   │    │ workers      │
   └──────┬───────┘    └──────────┘    └──────────────┘
          │ row of truth
          ▼
   ┌──────────────┐
   │  Trip DB     │   (sharded by trip_id)
   └──────────────┘
</pre>

### API contract (key endpoints)

```text
POST  /rides/request           → { tripId, status: REQUESTED }
POST  /rides/{id}/accept       (driver)
POST  /rides/{id}/start
POST  /rides/{id}/complete

POST  /drivers/{id}/location   { lat, lng, heading, timestamp }
GET   /drivers/nearby          { lat, lng, radiusKm, vehicleType }   (internal)
```

### Data model

```text
trips
  trip_id        PK  (Snowflake)
  rider_id, driver_id NULL
  pickup_lat, pickup_lng
  dest_lat, dest_lng
  status         (REQUESTED, ASSIGNED, IN_PROGRESS, COMPLETED, CANCELLED)
  created_at, accepted_at, started_at, completed_at
  fare_cents     NULL
  sharded by trip_id

drivers
  driver_id PK, name, vehicle_type, rating, region
  status: AVAILABLE | ON_TRIP | OFFLINE

driver_locations   (lives in the geo index, not the SQL DB)
  driver_id, lat, lng, geohash, updated_at
```

## Step 3 — Deep dive

### 3a — The geo index — answering "drivers near here"

Brute-forcing "for every available driver, compute distance" doesn't work at
500K drivers per region. Two production-grade options:

**Geohash buckets** (the simplest, widely used):

Encode each (lat, lng) as a hierarchical string — `9q8yyk` for downtown San
Francisco, `9q8yyj` for an adjacent cell. A prefix length controls cell size.

```text
prefix length 5 ≈ 4.9 km cells
prefix length 6 ≈ 1.2 km cells
prefix length 7 ≈ 153 m cells
```

To find drivers within ~1 km of (lat, lng):

```
1. Compute geohash6 of the pickup point
2. Look up the 9 cells (this one + 8 neighbors)
3. Linear scan within those cells (a few hundred drivers, not 500K)
4. Compute exact distance, sort, return top N available
```

Storage: a sorted set per cell, `cell_geohash -> [driver_id @ score]`, in
Redis. Each location update is a constant-time write to one set (and removal
from the prior cell).

**Quadtree / S2** is the alternative — recursive subdivision that adapts to
density (cities subdivide deeper than ocean). More accurate near boundaries;
harder to operate. Geohash is the standard interview answer.

### 3b — Sharding the geo index

Geographic data shards itself: split by **region** (San Francisco, NYC, London).
Each region has its own Redis cluster of cells. A request never crosses
regions — riders match to drivers in their region only.

What about *within* a region? Each Redis instance keeps the cells in its
slice (consistent hashing on `geohash` prefix). Hot cells (Times Square at 6pm)
need additional sub-sharding by vehicle type or by adding more replicas.

### 3c — Location-write hotspot

1.25M writes/sec globally — but per region, peak is ~250K/sec. Each driver
update is a small Redis op. Two design choices keep this cheap:

- **Direct write to Redis cluster**, not through a SQL DB. SQL would not
  survive this rate.
- **Sample, don't store every ping**. The geo index keeps **only the latest**
  location per driver (`ZADD` with score = timestamp). Historical traces go
  to a stream consumer (Kafka → cold storage), not the index.

A useful side effect: failed pings (driver offline) are detected by the
absence of an update for N seconds. A background sweeper marks stale entries
`OFFLINE` and removes them from the index.

### 3d — Matching — the hard part

The matching service does this for each request:

```text
1. Query geo index for available drivers within radius (start: 1 km).
2. Filter by vehicle type, rating, preferences.
3. Rank by ETA = distance / typical speed (could blend in driver acceptance
   rate, surge tier, fairness).
4. Pick top driver; send them an offer.
5. If declined / timed out (e.g. 20s), pick next.
6. If radius exhausted, expand (2 km, then 5 km).
```

**Two riders matching to the same driver** is the hard concurrency case.
The repo solves it with a service-wide `synchronized` block; the production
version uses a per-driver lock:

- The geo index's status field is updated atomically: `if status == AVAILABLE
  then set ON_TRIP`. In Redis this is a Lua script over the driver's hash. The
  first writer wins; the second sees `ON_TRIP` and moves on.
- A successful claim writes the new trip row and inserts a `MATCHED` event
  on Kafka so audit / notifications fire asynchronously.

### 3e — The trip state machine

```text
   REQUESTED ── match ──▶ ASSIGNED ── start ──▶ IN_PROGRESS ── complete ──▶ COMPLETED
       │                     │                       │
       └─── cancel ──▶ CANCELLED (any state can cancel, with different rules)
```

State transitions are validated by the trip service. The rules:

- Only **one writer** at a time per trip → use **optimistic concurrency
  control** on a `version` column (`UPDATE ... WHERE version = X SET version
  = X+1`). The repo's State pattern guards transitions in process; the same
  shape applies here at the row level.
- **State change events** go to Kafka, not the database trigger. Other
  services (fare calculator, ETA estimator, driver dashboard) read from there.

### 3f — Fare calculation

End of trip:

```text
fare = base + per_km * km + per_min * minutes
fare *= surge_multiplier(zone, time)
fare += tolls
```

Strategy pattern, exactly as in the repo. Surge is a separate service that
publishes per-zone multipliers (computed every minute based on
demand/supply imbalance). The fare service reads the snapshot active at
the *trip start time* — important: the rider sees the fare estimate at
request time, and we don't surprise them.

### 3g — Real-time updates to clients

Both rider and driver need real-time updates ("driver is 3 min away", "rider
cancelled"). Architecture:

<pre class="diagram">
   trip event ─▶ Kafka ─▶ Push gateway ─▶ WebSocket fan-out ─▶ client(s)
                                          │
                                          ▼
                                   FCM / APNS (when app is in bg)
</pre>

The push gateway maintains a WebSocket per active rider/driver. Trip events
fan out to the two parties involved. Idle riders disconnect; their
notifications fall back to FCM/APNS.

### 3h — Surge pricing

A separate service computes, per zone, every minute:

```text
demand  = ride requests in last 5 min in this zone
supply  = available drivers in zone
multiplier = clamp(f(demand / supply), 1.0, 5.0)
```

Published as `surge:{zone} -> multiplier` in Redis with a 1-min TTL. The
match service reads it during ranking (to bias toward zones with surplus
drivers) and the fare service reads it at trip-start time.

## Step 4 — Wrap up

### Bottleneck at 10× scale

10× drivers per region → 2.5M location pings/sec in the busiest region.
Mitigations:

- **Hierarchical geo sharding** (split by neighborhood) — each Redis instance
  handles a smaller, hotter slab.
- **Adaptive ping rate** — drivers in a slow zone ping every 8s instead of 4s.
- **Region splitting** — what counts as "one region" gets subdivided.

The match throughput is rarely the bottleneck — it's geo-write-heavy.

### Failure modes

| Failure | Mitigation |
|---|---|
| **Redis geo cluster down** | Failover replicas; matching degrades to slightly stale data; eventually pause requests |
| **Driver app loses GPS** | Last-known location with a stale flag; matching prefers fresh drivers |
| **Two matchers claim same driver** | Atomic CAS in Redis → one wins, other retries |
| **Surge runaway** | Hard cap (5×); rate-limit multiplier changes |
| **Trip-DB primary failover** | Trip writes block briefly; reads served from replicas |

### What's out of scope

- **Multi-rider pooling** (UberPool). Hard problem: routing, ETA fairness,
  multi-leg trip state.
- **Pre-scheduled rides.** Different write path, similar match logic.
- **Cross-border trips.** Region routing fails; rare enough to handle
  manually.

### Trade-off summary

| Choice | Take | Pay |
|---|---|---|
| Geohash buckets | Constant-time "near me" lookups | Cell boundary corner cases (check neighbors) |
| Per-region Redis cluster | Geographical locality + isolation | Operational footprint |
| Atomic CAS for assignment | No double-booking | A few wasted match attempts under contention |
| Last-location-only in index | Cheap writes | History lives elsewhere (Kafka stream) |
| Trip events on Kafka | Other services decoupled | Eventual on side stores |

<div class="revision" markdown="1">

**Revision card — Ride Sharing**

- **Geo index = geohash cells in Redis**; look up cell + 8 neighbors, scan ~few-
  hundred drivers, sort by distance.
- **Per-region clusters**; sub-shard hot regions by neighborhood.
- **Atomic CAS on driver status** → no double-booking. Same concurrency lesson
  as the repo's `synchronized requestRide`.
- **Trip state machine** with `version`-based optimistic locking; events on
  Kafka for everything downstream.
- **Surge** = per-zone multiplier in Redis, snapshot at request time.
- **Push updates** via WebSocket gateway; FCM/APNS as fallback.

</div>
