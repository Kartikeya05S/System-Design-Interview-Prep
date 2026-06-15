<div class="title-page">
<div class="title">Ride Sharing</div>
<div class="subtitle">A Complete System Design — LLD to Production HLD (Uber / Lyft)</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

A ride-sharing app — Uber, Lyft, Ola, Bolt — braids two distinct
distributed-systems problems together. One is **geo-spatial proximity
search** at the scale of millions of moving drivers ("find drivers
near this pickup point right now"). The other is a **long-running
stateful workflow** with strict consistency invariants (the trip
state machine: REQUESTED → ASSIGNED → IN_PROGRESS → COMPLETED, and
each transition must not double-book the driver).

This book takes a ride-sharing service from the in-process LLD
(the repo's `RideService` with `synchronized requestRide`) to the
production architecture matching millions of riders to nearby
drivers in real time across regions.

Two ladders:

- **The LLD ladder.** Riders, drivers (with status), trips (with
  lifecycle), pluggable matching and pricing strategies, and a
  service-wide lock to prevent double-booking.
- **The HLD ladder.** Per-region geo-indexes (geohash cells in
  Redis) absorbing millions of location pings per second; an
  atomic CAS on driver status making the LLD's lock distributed;
  trip state machines with versioned optimistic locking; surge
  pricing as a stream-processing problem; push updates via
  WebSocket gateways; payment and fare computation on side paths.

Alex Xu's 4-step framework for the HLD half; the 6-step LLD
playbook for the LLD half.

# Part I — The Problem

## Chapter 1 — What a ride-sharing app actually does

The user opens the app:

```text
1. Rider opens app, sees nearby drivers as moving icons on a map.
2. Rider taps "Request"; selects pickup + destination.
3. Within seconds, a driver is assigned.
4. Both rider and driver see each other's live location.
5. Driver arrives; trip starts.
6. Trip ends at destination.
7. Fare charged; receipt sent.
```

Seven steps. Each is a small distributed-systems problem:

| Step | Behind the scenes |
|---|---|
| 1 | Geo index of all available drivers; returned a few hundred near the rider |
| 2 | Request validated, persisted, fan-out to matching service |
| 3 | Matching service picks driver; ATOMIC CAS on driver status |
| 4 | WebSocket fan-out of location updates to both parties |
| 5 | State transition; clock starts |
| 6 | Distance calculation; ETA; route data; trip ends |
| 7 | Fare service computes; payment service charges |

The hard parts:

- **Driver location pings (millions/sec)** must be absorbed without
  the location service melting.
- **Matching must be atomic.** Two riders pinging the same
  millisecond cannot get the same driver.
- **Trip state must be consistent.** Driver can't be on two trips
  simultaneously; fares can't be charged twice.
- **Surge pricing must compute fast enough** to quote a price at
  request time.

### Where the system lives

```text
   driver app ─ location ─▶ ┌──────────────────┐
                             │ Location service │ ──▶ Geo index
                             │ (writes per 4s)  │     (Redis cells)
                             └──────────────────┘
                                       ▲
                                       │ queries (nearby drivers)
   rider app ─ request ──▶ ┌──────────────────┐
                            │ Matching service │
                            │ (atomic claim)   │
                            └──────────────────┘
                                       │
                                       ▼
                            ┌──────────────────┐
                            │ Trip service     │  state machine,
                            │  (state, version)│  versioned
                            └──────────────────┘
                                       │ events
                                       ▼
                            Kafka ──▶ {Pricing, Notifications,
                                       Audit, ETA, Analytics}
```

**Reading the diagram.** Three core services + their event-driven
fanouts:

- **Location service**: high-write, low-read — millions of driver
  pings per second, geo-indexed.
- **Matching service**: low-write, low-read but **must be atomic**.
- **Trip service**: stateful, with a strict state machine,
  versioned for optimistic concurrency.

These three are the "hot" core. Everything else (pricing, ETA,
notifications, audit) consumes from Kafka asynchronously.

## Chapter 2 — Clarifying requirements (Alex Xu, Step 1)

### Functional requirements

**Must-have**
- Riders **request a ride** (pickup + destination).
- System **matches** the rider to a nearby available driver.
- Driver **accepts or declines** the offer.
- **Trip lifecycle**: REQUESTED → ASSIGNED → IN_PROGRESS → COMPLETED
  (or CANCELLED).
- Drivers stream **location** every ~4 seconds.
- **Fare** computed at trip end (distance + time + surge).
- **Payment** charged automatically.

**Should-have**
- **Surge pricing** based on demand/supply imbalance.
- **Real-time location updates** visible to both parties during
  the trip.
- **Trip history** for both rider and driver.
- **Cancellation** with refund logic.

**Out of scope**
- Multi-rider pooling (UberPool) — hard problem; mention as
  extension.
- Pre-scheduled rides — different workflow.
- Cross-border trips — rare; manual handling.

### Non-functional requirements

| Quality | Target |
|---|---|
| **Match latency** | < 5 sec (target 2s median) |
| **Location ingest** | 1.25M pings/sec globally |
| **Match QPS** | 50K/sec peak |
| **No double-booking** | Hard requirement: one driver per active trip |
| **Trip state consistency** | Strong — driver can't be in two states |
| **Payment correctness** | Strong — single charge per trip |
| **Multi-region** | Each region operates locally |

Two dominant qualities:

> *"This is a write-heavy geo-spatial system combined with a
> strictly-consistent trip state machine and atomic driver
> claim."*

Memorize: **write-heavy, geo-spatial, strictly-consistent,
atomic-claim**.

### Assumptions

1. **Driver identity** is established (separate auth service).
2. **Location data** is GPS — accurate to ~10 m.
3. **Map / routing** is from an external service (Google Maps API,
   or our own routing service).
4. **Each driver has one device active**.
5. **Region** is a static partition (city / metro).

### Out of scope

| Excluded | Why |
|---|---|
| Multi-rider pooling | Complex routing problem; warrants its own design |
| Driver onboarding flow | Separate product (auth, KYC) |
| Surge optimization model | Separate ML problem |
| Map rendering | Client-side concern |

## Chapter 3 — Back-of-envelope estimation

### The first number: driver pings

```text
active drivers globally (peak)       =  5,000,000
ping interval per driver              =  4 sec
pings per second globally             = 5M / 4 = 1.25M/sec
per region (large city, say SF)       = ~250K/sec
```

**1.25M location pings per second.** This is the dominant write
load.

### The second number: ride requests

```text
active riders globally               = 10M
trips per rider per day              = 0.5 (most are passive)
trips per day                        = 5M
requests per second average           = 5M / 86,400 ≈ 60
peak factor (rush hour, 1000×)        → 50,000/sec
```

**50K requests/sec at peak** — modest compared to driver pings.

### The third number: avg trip + storage

```text
avg trip length                  = 20 min
avg trip data                    ≈ 2 KB (request + assignment + lifecycle + fare)
trips per year                   = 5M × 365 = 1.8B
trip storage / year              = 1.8B × 2 KB ≈ 3.6 TB
+ location traces                = ~10× = 36 TB/year
                          total  ≈ 40 TB/year
```

**~40 TB/year** including location traces. Sharded storage covers
a decade.

### The fourth number: hot regions

```text
top regions concentrate traffic. Manhattan + LA + London = ~30%
of global volume.
```

Hot regions need **more shards** per geographic area. Per-region
clusters are mandatory.

### What the numbers tell us

- **Location pings are the dominant load** — Redis geo-index is
  the answer.
- **Matching is modest QPS but high concurrency** — must be
  atomic per driver.
- **Storage is moderate** — sharded SQL handles a decade.
- **Per-region clusters** are necessary; hot regions need
  sub-sharding.

## Chapter 4 — One sentence

> *"We're building a ride-sharing platform: 1.25M location
> pings/sec absorbed by per-region geohash indexes in Redis,
> 50K match-requests/sec served by an atomic CAS on driver
> status, trip state machines with versioned optimistic
> locking, surge pricing computed every minute from
> demand/supply ratios, and WebSocket fan-out of live updates
> to both rider and driver."*
