<div class="title-page">
<div class="title">Parking Lot</div>
<div class="subtitle">A Complete System Design — LLD + Scaling to a Multi-Property SaaS</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

Parking Lot is the **hello-world of LLD interviews**. Multi-floor,
multi-vehicle, pluggable pricing — and exactly **one hard part**:
two cars must never get the same spot. This book takes the repo's
`Design Parking Lot/` LLD up to a multi-property parking SaaS
(ParkWhiz / SpotHero shape).

# Part I — The Problem

## Chapter 1 — What a parking lot system does

A car arrives at a lot:

```text
1. Drives to entry; presses a button or scans a plate.
2. System issues a ticket with the assigned spot.
3. Car parks. Stays for some duration.
4. Driver returns; presents ticket at exit.
5. System computes fee based on duration; charges.
6. Gate opens; spot is freed.
```

Six steps; one critical invariant: **no double-assignment of
spots**.

## Chapter 2 — Requirements

### Functional
- Multi-floor lot with **spots of different sizes** (small,
  medium, large).
- **Vehicle types** (bike, car, truck) each fit specific spot
  sizes.
- **Enter** issues a ticket; **exit** charges a fee.
- **Pluggable pricing** — flat rate, time-based, vehicle-type-based.
- Display current availability.

### Non-functional
- **Concurrent entries must not double-book**.
- Single-process LLD (multi-property in Part III).
- **Extensible**: new vehicle types, new pricing rules.

### Out of scope
- Reservations (covered in scale-up).
- License-plate readers / payment integrations.
- Real-time map for drivers.

## Chapter 3 — One sentence

> *"A multi-floor parking lot with size-matched spots, atomic
> entry that issues tickets without double-booking, and a
> Strategy-pattern pricing engine that swaps fee rules without
> touching the lot logic."*

# Part II — Low-Level Design

## Chapter 4 — The six-step playbook

1. **Scope.** Multi-floor lot; multi-vehicle; pluggable pricing.
2. **Nouns.** `Vehicle`, `VehicleType`, `ParkingSpot`, `SpotSize`,
   `ParkingFloor`, `ParkingLot`, `ParkingTicket`, `PricingStrategy`,
   `ParkingService`.
3. **Behaviors.** `service.enter(vehicle)`, `service.exit(ticketId)`,
   `lot.getAvailability()`.
4. **Pattern.** **Strategy** for pricing.
5. **API.** Above.
6. **Hard part.** `enter()` must atomically find a free spot AND
   mark it taken.

## Chapter 5 — The class diagram

```text
                ┌──────────────────────┐
                │ ParkingService       │
                │  parkingLot           │
                │  pricingStrategy      │
                │  activeTickets: Map   │
                │  ──────────────       │
                │  enter(vehicle)       │
                │  exit(ticketId)       │
                │  getAvailability()    │
                └──────────┬───────────┘
                            │
                            ▼
                ┌──────────────────────┐
                │ ParkingLot           │
                │  floors: List         │
                │  ──────────────       │
                │  parkVehicle(v)       │ ← synchronized
                │  releaseSpot(ticket)  │
                └──────────┬───────────┘
                            │ owns
                            ▼
                ┌──────────────────────┐
                │ ParkingFloor         │
                │  floorNumber          │
                │  spotsBySize: Map     │
                │  ──────────────       │
                │  findAvailable(size)  │
                │  markOccupied         │
                │  markAvailable        │
                └──────────┬───────────┘
                            │ owns
                            ▼
                ┌──────────────────────┐
                │ ParkingSpot          │
                │  id, size, occupied   │
                │  ──────────────       │
                │  park(vehicle)        │
                │  release()            │
                └──────────────────────┘

   Vehicle, VehicleType: BIKE / CAR / TRUCK
   SpotSize: SMALL / MEDIUM / LARGE
   ParkingTicket: vehicle, spot, floor#, entryTime, exitTime?, fee?
   PricingStrategy: FlatRate / VehicleTypePricing / TimedPricing
```

**Reading the diagram.** Three layers (Lot → Floor → Spot)
plus the orchestrator (Service), a value object (Ticket), and the
swappable pricing strategy.

The signature pattern is **Strategy for pricing**. The signature
hard part is **atomic find-and-claim** of a spot.

## Chapter 6 — Code walkthrough

### 6.1 The Vehicle and Spot enums

```java
public enum VehicleType { BIKE, CAR, TRUCK }
public enum SpotSize { SMALL, MEDIUM, LARGE }

public class Vehicle {
    private final String plate;
    private final VehicleType type;
}

public class ParkingSpot {
    private final String id;
    private final SpotSize size;
    private Vehicle parkedVehicle;

    public synchronized boolean park(Vehicle v) {
        if (parkedVehicle != null) return false;
        parkedVehicle = v;
        return true;
    }
    public synchronized void release() {
        parkedVehicle = null;
    }
    public boolean isAvailable() { return parkedVehicle == null; }
}
```

**Per-spot synchronization** for `park` and `release`. But the
service-level `enter` still needs to coordinate the **find +
claim** as one atomic step.

### 6.2 The Floor

```java
public class ParkingFloor {
    private final int floorNumber;
    private final Map<SpotSize, List<ParkingSpot>> spotsBySize = new HashMap<>();

    public ParkingSpot findAvailableSpot(SpotSize required) {
        // Try the exact size, then larger sizes
        for (SpotSize size : List.of(required, larger(required), evenLarger(required))) {
            if (size == null) break;
            for (ParkingSpot spot : spotsBySize.getOrDefault(size, List.of())) {
                if (spot.isAvailable()) return spot;
            }
        }
        return null;
    }

    public Map<SpotSize, Integer> getAvailability() {
        Map<SpotSize, Integer> avail = new HashMap<>();
        for (SpotSize s : SpotSize.values()) {
            int count = (int) spotsBySize.getOrDefault(s, List.of())
                .stream().filter(ParkingSpot::isAvailable).count();
            avail.put(s, count);
        }
        return avail;
    }
}
```

**Notice the "size promotion"** logic: if a car needs MEDIUM but
none free, take LARGE. Bikes go in SMALL → MEDIUM → LARGE.

The `findAvailableSpot` is a linear scan — fine for hundreds of
spots; HLD uses indexed structures.

### 6.3 The Lot (the critical section)

```java
public class ParkingLot {
    private final List<ParkingFloor> floors;

    public synchronized ParkingTicket parkVehicle(Vehicle vehicle) {
        SpotSize required = getRequiredSize(vehicle.getType());
        for (ParkingFloor floor : floors) {
            ParkingSpot spot = floor.findAvailableSpot(required);
            if (spot != null && spot.park(vehicle)) {
                return new ParkingTicket(vehicle, spot,
                    floor.getFloorNumber(), LocalDateTime.now());
            }
        }
        return null; // lot full
    }

    public synchronized void releaseSpot(ParkingTicket ticket) {
        ticket.getSpot().release();
    }

    private SpotSize getRequiredSize(VehicleType type) {
        return switch (type) {
            case BIKE -> SpotSize.SMALL;
            case CAR -> SpotSize.MEDIUM;
            case TRUCK -> SpotSize.LARGE;
        };
    }
}
```

**The whole method is `synchronized`.** This is the LLD's
solution to the double-booking problem:

Without `synchronized`:
1. Thread A calls `findAvailableSpot()` → returns spot S.
2. Thread B calls `findAvailableSpot()` → returns same spot S.
3. Both call `spot.park(vehicle)` — only one wins, but both have
   tickets pointing at the same physical spot.

With `synchronized`:
- B waits for A to finish.
- B sees S is already taken; tries next.
- Each thread gets a distinct spot or `null` if full.

The whole `find → claim → ticket` chain is **one critical
section**. This is the lesson the LLD is built around.

### 6.4 The Service + Pricing

```java
public class ParkingService {
    private final ParkingLot lot;
    private final PricingStrategy pricing;
    private final Map<String, ParkingTicket> activeTickets = new ConcurrentHashMap<>();

    public ParkingTicket enter(Vehicle v) {
        ParkingTicket t = lot.parkVehicle(v);
        if (t != null) activeTickets.put(t.getId(), t);
        return t;
    }

    public ParkingTicket exit(String ticketId) {
        ParkingTicket t = activeTickets.remove(ticketId);
        if (t == null) return null;
        LocalDateTime exitTime = LocalDateTime.now();
        Duration duration = Duration.between(t.getEntryTime(), exitTime);
        double fee = pricing.calculateFee(t.getVehicle(), duration);
        t.closeTicket(exitTime, fee);
        lot.releaseSpot(t);
        return t;
    }
}

public interface PricingStrategy {
    double calculateFee(Vehicle vehicle, Duration duration);
}

public class FlatRatePricing implements PricingStrategy {
    private final double dailyRate;
    public double calculateFee(Vehicle v, Duration d) {
        return Math.ceil(d.toHours() / 24.0) * dailyRate;
    }
}

public class VehicleTypePricing implements PricingStrategy {
    private final Map<VehicleType, Double> hourlyByType;
    public double calculateFee(Vehicle v, Duration d) {
        double hours = Math.ceil(d.toMinutes() / 60.0);
        return hourlyByType.get(v.getType()) * hours;
    }
}
```

**Two clean abstractions:**
1. **`activeTickets` in `ConcurrentHashMap`** — exits don't
   interfere (each ticket independent).
2. **`PricingStrategy` is pluggable** — new pricing model = new
   class.

A "weekend rate" pricing is one new class; nothing else changes.
That's the **Strategy pattern** earning its keep.

## Chapter 7 — Concurrency analysis

| Race | Fix |
|---|---|
| Two threads claim same spot | `synchronized parkVehicle` |
| Exit while enter in flight | Per-spot `synchronized park/release`; `ConcurrentHashMap` for tickets |
| Concurrent availability query | Read of in-memory state; eventually consistent (mostly accurate) |
| Vehicle with invalid type | Validated at `enter` |

The crucial invariant: **one spot, one vehicle at a time**.
Enforced by the synchronized find-and-claim at the lot level.

## Chapter 8 — Refinement: per-floor lock

The service-wide `synchronized` is the LLD's simple answer. For
high-traffic lots, **per-floor locks** are the natural
refinement:

```java
public ParkingTicket parkVehicle(Vehicle v) {
    SpotSize required = getRequiredSize(v.getType());
    for (ParkingFloor floor : floors) {
        ParkingTicket t = floor.tryPark(v, required);
        if (t != null) return t;
    }
    return null;
}

// In ParkingFloor:
public synchronized ParkingTicket tryPark(Vehicle v, SpotSize required) {
    ParkingSpot spot = findAvailableSpot(required);
    if (spot == null) return null;
    spot.park(v);
    markOccupied(spot);
    return new ParkingTicket(v, spot, floorNumber, LocalDateTime.now());
}
```

Now two cars on different floors enter in parallel. Mention this
upgrade in the interview; implementing it is overkill unless
asked.

## Chapter 9 — Tests

| Scenario | Assertion |
|---|---|
| Park a car | Returns ticket with MEDIUM spot |
| Park a bike when no SMALL spots | Falls back to MEDIUM, then LARGE |
| Park a truck when no LARGE spots | Returns null (truck can't fit smaller) |
| Two simultaneous parks | No double-assignment; each gets a distinct spot |
| Exit | Spot is freed; fee computed; ticket closed |
| Park into full lot | Returns null |
| 100 threads parking | All correctly placed; counts match |

## Chapter 10 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Service-wide `synchronized` | Simple, correct | Single bottleneck; per-floor is better |
| Size promotion | Bikes don't waste a SMALL spot when MEDIUM is open | Larger vehicles can't downgrade |
| Strategy for pricing | New rates drop in | One more interface |
| In-memory state | Fast | Lost on restart; HLD persists |

# Part III — Scaling to a Multi-Property SaaS

## Chapter 11 — From one lot to thousands

One synchronized lot becomes **ParkWhiz / SpotHero** — thousands
of properties, millions of monthly spots, reservations, dynamic
pricing, partner integrations.

### 11.1 Architecture

```text
   user ─▶ CDN ─▶ API LB ─▶ ┌──────────────┐
                            │ Parking API  │
                            └──────┬───────┘
                                    │
              ┌──────────────────┬─┴─────────────────┐
              ▼                  ▼                    ▼
       ┌──────────────┐   ┌──────────────┐   ┌──────────────┐
       │ Reservation  │   │ Availability │   │ Pricing      │
       │ service      │   │ cache (Redis)│   │ engine       │
       │ (sharded by  │   │ aggregated   │   │ (per-property│
       │  property_id)│   │              │   │  rates)      │
       └──────┬───────┘   └──────────────┘   └──────────────┘
              │
              ▼
       ┌────────────────────────┐   CDC   ┌────────────────┐
       │ Spots DB (sharded by   │ ──────▶ │ Kafka          │
       │  property_id)          │         │ availability   │
       └────────────────────────┘         └────┬───────────┘
                                                ▼
                                         ┌──────────────┐
                                         │ Search index │
                                         │ (geo / ES)   │
                                         └──────────────┘
```

### 11.2 The interesting twist: reservations + walk-ups

The LLD has only walk-ups. SaaS has two competing demands on the
same physical pool:

- **Reservations** are claimed before arrival.
- **Walk-ups** can take any spot not currently reserved.

Two models:

| Model | How | Trade-off |
|---|---|---|
| **Earmarked pool** | Carve out N spots for reservations | Wasted capacity if reservations no-show |
| **Floating reservations** | Reservation entitles to any open spot | Fairness when full is harder |

Most products: **earmarked with dynamic adjustment**.

### 11.3 The atomic primitive scales unchanged

`enter()` becomes `claimSpot(propertyId, ...)` — same logic,
shard-local to that property. **Each property is one synchronized
domain** (or one row in SQL with `SELECT FOR UPDATE`).

### 11.4 Geo / map availability

The map view ("parking near here") is a **separate read path**:

- Property documents (with lat/lng + available count) in ES
  indexed by geohash.
- CDC from spots DB updates the index.
- Map endpoint queries by viewport bounds + filters; CDN caches.

### 11.5 Dynamic pricing

A **per-property pricing engine** consumes CDC events and emits
"current rate" updates. Reservation service reads the rate at
booking time; walk-ups see live rate.

## Chapter 12 — Wrap-up

**What survives**: the LLD's class model. `ParkingSpot`,
`ParkingFloor`, `ParkingLot`, `PricingStrategy` — all run inside
the per-property domain. The **`synchronized`** of the LLD
becomes a per-property atomic operation in SQL.

## Chapter 13 — Revision card

<div class="revision" markdown="1">

**Revision card — Parking Lot**

**LLD**
- **The whole find-and-claim** is one critical section
  (`synchronized parkVehicle`).
- **Strategy** for pricing.
- Size promotion: bikes can take MEDIUM/LARGE if SMALL is full.
- **Per-floor lock** is the natural refinement (mention; don't
  always build).

**Scale-up (SaaS)**
- **Shard by `property_id`** so each property's contention stays
  local.
- **Earmark** a slice for reservations; dynamically adjust.
- **Geo index** (geohash) for map; updated via CDC.
- **Dynamic pricing engine** reads CDC.

**Hard part**: no double-assignment. Solved by `synchronized` in
LLD; SQL row lock per property in HLD.

</div>

## Chapter 14 — Elevator pitch

> *"Three-layer model (Lot → Floor → Spot) with size-matched
> placement; the whole find-and-claim runs in one synchronized
> block to prevent double-booking; pricing is a Strategy.
> At scale, each property is sharded by `property_id` so the
> atomic claim is per-property; reservations are earmarked with
> dynamic split; a geo-indexed map service uses CDC from the
> spots DB."*
