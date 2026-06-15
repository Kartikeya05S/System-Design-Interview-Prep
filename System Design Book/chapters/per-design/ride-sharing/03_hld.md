# Part III — High-Level Design

The LLD assumed a synchronized in-process service and a linear
search over drivers. Production absorbs millions of location pings
per second, distributes drivers across geohash cells, and
guarantees atomic driver claim across regions.

Alex Xu's four steps.

## Chapter 12 — Step 1 recap

From Part I:
- 1.25M location pings/sec globally.
- 50K match requests/sec at peak.
- ~40 TB/year storage.
- Per-region clusters; hot regions need sub-sharding.

Dominant qualities: **write-heavy, geo-spatial, strictly-consistent,
atomic-claim**.

## Chapter 13 — Step 2: propose the design

### 13.1 The architecture

<pre class="diagram">
                    DRIVER LOCATION PIPELINE
                    ────────────────────────
   driver app ── location ──▶ ┌──────────────────────┐
                              │ Location ingest      │
                              │ gateway (per region) │
                              └─────────┬────────────┘
                                        │
                                        ▼
                              ┌──────────────────────┐
                              │ Geo index (Redis     │  ZADD per cell
                              │ cluster per region)  │  with driver_id
                              │ keys: geohash6:cell  │  by recency score
                              └──────────────────────┘

                    MATCHING + TRIP PIPELINE
                    ────────────────────────
   rider app ── request ──▶ ┌──────────────────────┐
                            │ Matching service     │
                            │ (stateless; queries  │
                            │  geo index)          │
                            └─────────┬────────────┘
                                      │ atomic CAS on driver status
                                      ▼
                            ┌──────────────────────┐
                            │ Driver status KV     │   (Redis)
                            │ + Trip service       │   sharded by trip_id
                            │ (sharded SQL)        │   versioned rows
                            └─────────┬────────────┘
                                      │ events
                                      ▼
                            ┌──────────────────────┐
                            │ Kafka                │
                            └─────────┬────────────┘
                                      │
              ┌───────────────────────┼─────────────────────┐
              ▼                       ▼                     ▼
         ┌──────────┐           ┌──────────┐         ┌──────────┐
         │ Fare /   │           │ Surge    │         │ Push     │
         │ Payment  │           │ Pricing  │         │ gateway  │
         └──────────┘           └──────────┘         │ (WS)     │
                                                      └──────────┘
</pre>

**Reading the diagram.** Two pipelines:

**Driver location pipeline (top):**
1. Driver app sends location every 4s to nearest regional gateway.
2. Gateway pushes update into the regional Redis geo-index.
3. **Only the latest location is kept** (ZADD overwrites by
   driver_id); historical trace goes elsewhere (Kafka stream for
   analytics).

**Matching + trip pipeline (bottom):**
1. Rider sends request to matching service.
2. Matching service queries geo-index for available drivers near
   pickup.
3. **Atomic CAS on driver status** — the first one wins; others
   try the next driver.
4. Trip row inserted; events emitted to Kafka.
5. **Async consumers**: fare/payment compute, surge updates,
   push gateways forward WebSocket frames to both parties.

The two pipelines have very different characteristics — location
is write-heavy (1.25M/sec); matching is medium-write but
**must be atomic per driver**.

### 13.2 API contract

```text
POST /v1/rides/request                 (rider)
  body: { source: {lat, lng}, destination, vehicleType }
  → 200 { tripId, status: REQUESTED }

POST /v1/rides/{tripId}/accept         (driver - in-app)
  → 200 { status: ASSIGNED }

POST /v1/rides/{tripId}/start          (driver)
  → 200 { status: IN_PROGRESS }

POST /v1/rides/{tripId}/complete       (driver)
  → 200 { status: COMPLETED, fare: 12.50 }

POST /v1/drivers/{id}/location         (driver, every 4s)
  body: { lat, lng, heading?, speed? }
  → 204

GET /v1/drivers/nearby                 (internal, used by matching)
  query: lat, lng, radiusKm, vehicleType
  → { drivers: [{id, lat, lng, etaSec}], ... }
```

### 13.3 Data model

```text
drivers                                  (sharded by driver_id)
  driver_id PK, name, vehicle_type, rating, region, license_no
  status enum (AVAILABLE, ON_TRIP, OFFLINE)
  current_location (lat, lng)
  status_version BIGINT                   ← used for CAS

driver_locations                          (in Redis, not SQL)
  key: geo:{region}:{cell}                 ← geohash level-6 cell
  type: ZSET
  members: driver_id, score: last_update_ts

trips                                     (sharded by trip_id)
  trip_id PK (Snowflake)
  rider_id, driver_id NULL initially
  pickup_lat, pickup_lng, dest_lat, dest_lng
  status enum
  status_version BIGINT                   ← optimistic locking
  fare DECIMAL NULL
  created_at, accepted_at, started_at, completed_at

surge                                     (per zone, in Redis)
  key: surge:{zone}
  val: multiplier (DOUBLE)
  TTL: 1 min

trip_events                               (Kafka topic, audit)
  trip_id, type, ts, metadata
```

## Chapter 14 — Step 3: Deep dive — geo index

The most interesting piece. How do we find "drivers within 1 km of
this pickup point" out of millions of moving drivers?

### 14.1 Geohash buckets

Encode each (lat, lng) as a hierarchical string. A prefix length
controls the cell size.

```text
geohash level    cell size
   4              ~20 km
   5              ~5 km
   6              ~1.2 km          ← we use this
   7              ~150 m
   8              ~20 m
```

A geohash-level-6 cell is about 1.2 km on a side — perfect for
"nearby" lookups in a city.

For each cell, we maintain a **Redis sorted set** of drivers in
that cell:

```text
key:   geo:{region}:{geohash6}
type:  ZSET
val:   driver_id (member), last_update_ts (score)
```

Drivers update their location:

```text
1. Compute geohash6(driver.lat, driver.lng).
2. If different from last cell, remove from old cell, add to new.
3. ZADD geo:{region}:{cell6} ts driver_id
4. EXPIRE the entry (driver heartbeat = freshness check).
```

### 14.2 Querying nearby drivers

To find "drivers within ~1 km of (lat, lng)":

```text
1. Compute geohash6(query_lat, query_lng).
2. Look up the cell + its 8 neighbors (3×3 grid of cells).
3. ZRANGE each — typically a few hundred drivers total.
4. For each candidate, compute exact distance (Haversine).
5. Filter by radius; sort by distance; return top N.
```

**Why 8 neighbors?** A query point near a cell boundary might
have drivers in the adjacent cell that are actually closer than
drivers in its own cell. Checking neighbors avoids missing them.

**Performance**: querying 9 cells with maybe 100 drivers each =
~900 candidates. Hashing + Haversine on each = <1 ms.

### 14.3 Per-region sharding

The geo index is naturally **sharded by region** — Tokyo cells
live in the Tokyo Redis cluster; San Francisco cells in the SF
cluster. A request never crosses regions for nearby drivers.

Within a region, the Redis cluster uses cluster mode (consistent
hashing on the cell key). Adding/removing nodes only re-maps
~1/N of the cells.

### 14.4 Hot cell mitigation

Some cells are way hotter than others (Times Square at rush hour).
Two mitigations:

**Sub-sharding hot cells.** A single ZSET can have millions of
operations per second; if one cell exceeds that, split into
`cell:0`, `cell:1`, ..., assigning drivers randomly. Queries hit
all of them.

**Replicas + read scaling.** Hot cells get more replicas; reads
load-balanced.

## Chapter 15 — Step 3: Deep dive — atomic driver claim

Two rider requests at the same millisecond can find the same
nearest driver. **Only one can claim them.**

### 15.1 The CAS approach

Driver status lives in Redis (or in a small fast SQL table):

```text
key: driver:{driver_id}
val: { status, status_version }
```

The matching service does:

```lua
-- KEYS = driver key
-- ARGV = expected_status, new_status, expected_version

local current = redis.call('HMGET', KEYS[1], 'status', 'status_version')
if current[1] == ARGV[1] and current[2] == ARGV[3] then
    redis.call('HMSET', KEYS[1],
        'status', ARGV[2],
        'status_version', current[2] + 1)
    return 1
else
    return 0  -- claim failed; somebody else got there
end
```

**Atomically check status + version, update if match.** Two
simultaneous claims: one returns 1, the other returns 0.

The matching service, on a 0 return, **picks the next-nearest
driver** and retries. Usually the first driver wins; the second
attempt almost always succeeds.

### 15.2 The retry loop

```python
def claim_driver(candidates, ...):
    for driver in candidates:
        if claim_via_cas(driver):
            return driver
    return None  # no driver available
```

Bounded retry — typically the list has 5-10 candidates near the
pickup. If all fail, no match available.

## Chapter 16 — Step 3: Deep dive — trip state machine

The trip has a strict state machine:

```text
REQUESTED ── match ──▶ ASSIGNED ── start ──▶ IN_PROGRESS ── complete ──▶ COMPLETED
    │                     │                       │
    └─ cancel ──▶ CANCELLED (any state can cancel)
```

Each transition is validated. **Stored in SQL with a `status_version`
column**:

```sql
UPDATE trips
   SET status = 'IN_PROGRESS',
       status_version = status_version + 1,
       started_at = NOW()
 WHERE trip_id = :id
   AND status = 'ASSIGNED'
   AND status_version = :expected_version;
```

If zero rows updated → the state isn't what we expected; reject
the operation. Versioned optimistic locking.

### 16.1 Why this matters

A driver's mobile app might lose connectivity and **retry the
start-trip request**. Without versioned CAS, two retries could
both succeed; with it, the first wins and the retry fails
gracefully (or returns the existing state).

This is the **same CAS pattern** as the driver claim, applied to
trip state.

## Chapter 17 — Step 3: Deep dive — surge pricing

Surge is a multiplier per zone, computed from demand/supply ratios.

### 17.1 The pipeline

```text
1. Trip events stream to Kafka (request, complete, cancel).
2. Stream processor (Flink) groups by zone in 1-minute windows.
3. For each zone: compute (requests / available drivers).
4. Map to multiplier via function (e.g., piecewise linear).
5. Write to Redis: surge:{zone} → multiplier, TTL 1 min.
```

The multiplier:
```text
demand/supply  →  multiplier
   < 0.5             1.0
   0.5–1.0           1.0
   1.0–1.5           1.2
   1.5–2.0           1.5
   2.0–3.0           2.0
   > 3.0             3.0 (cap)
```

### 17.2 Where surge is applied

**At request time**, the matching service quotes the price:

```python
def quote(pickup, destination):
    zone = zone_of(pickup)
    multiplier = redis.get(f"surge:{zone}") or 1.0
    base_price = pricing.calculate(pickup, destination)
    return base_price * multiplier
```

The multiplier is **snapshot at request time** and stored on the
trip. The driver and rider see the same final fare.

### 17.3 Surge is eventually consistent

Surge changes every minute (the Flink window). A request 100ms
before the window updates uses the old multiplier; a request 100ms
after uses the new one. **Acceptable** — riders see surge in their
fare quote before booking.

## Chapter 18 — Step 3: Deep dive — real-time updates

Both rider and driver need live updates: driver location, ETA,
trip state changes.

### 18.1 WebSocket gateways

```text
rider app ── WebSocket ──▶ Gateway ─┐
                                      │
driver app ── WebSocket ──▶ Gateway ─┤  per-trip channel
                                      │
                            Kafka subscriber ←── trip events
```

Both parties subscribe to a per-trip channel. The gateway:
1. Reads trip events from Kafka.
2. Routes events to the WebSocket connections for that trip.

This is the **same architecture as the Chat System** — stateless
gateways, registry mapping users to gateways, Kafka as the event
backbone.

### 18.2 Location updates during the trip

The driver's location pings (every 4s) are also forwarded to the
rider's WebSocket — they see the car moving on the map.

```text
driver pings → ingest → also publishes to trip:{trip_id} channel
                              ↓
                       rider's WebSocket
```

This is more **selective** than the geo-index update — only when
a driver is on a trip and the rider is subscribed.

## Chapter 19 — Step 3: Deep dive — payment

Fare computation is async. At trip end:

```text
1. complete-trip event published.
2. Fare service consumes; recomputes (distance × pricing × surge).
3. Payment service receives; charges the rider's payment method.
4. Receipt emitted.
```

**Idempotency is critical.** A payment retry must not charge
twice. Use the `trip_id` as the idempotency key with the payment
provider; retries return the existing charge.

**Failure path:** if payment fails after multiple retries, mark
the trip's payment status as FAILED; route to a dunning process.
The driver has already done the work; the rider gets billed later
via a different mechanism (account hold, escalation).

## Chapter 20 — Step 4: Wrap up

### 20.1 At 10× scale

10× location pings = 12.5M/sec globally. Per region grows
proportionally. Same Redis architecture; more shards.

### 20.2 At 100× scale

Per-region clusters double in size. Cross-region trips (rare)
require coordination — usually one region "owns" the trip and
others observe.

### 20.3 Failure modes

| Failure | Mitigation |
|---|---|
| Location ingest gateway down | Drivers reconnect to another; brief blank in geo-index |
| Geo-index Redis shard down | Drivers' last-known location stale; matching falls back to slightly older data |
| Matching service overload | Rate-limit requests; queue; show "wait time longer than usual" |
| Driver status CAS fails repeatedly | Retry with backoff; eventually report no driver |
| Trip service shard down | Affected trips paused; status reads from cache |
| Payment service down | Trip COMPLETED but PAYMENT_PENDING; reconcile later |
| Surge service down | Use last cached multiplier; ignore real-time changes |
| WebSocket gateway crash | Both parties reconnect; resume |

### 20.4 What's out of scope

- **UberPool / shared rides** — complex routing problem.
- **Pre-scheduled rides** — different workflow.
- **Cross-border trips** — rare; manual handling.
- **Driver onboarding (KYC, background checks)** — separate
  product.

### 20.5 Trade-off summary

| Choice | Take | Pay |
|---|---|---|
| Geohash cells in Redis | O(1) per location update; O(neighbors) per query | Boundary edge cases (check neighbors) |
| Per-region clusters | Locality; isolation | More ops to manage |
| CAS on driver status | No double-booking | Retry loop on contention |
| Versioned trip rows | Safe state transitions | Slightly more SQL |
| Kafka for trip events | Decoupled fare/surge/notifications | Eventual consistency on side stores |
| WebSocket gateways | Real-time updates | Connection state to manage |
| 1-min surge window | Fresh enough; cheap to compute | Slight delay on demand changes |
