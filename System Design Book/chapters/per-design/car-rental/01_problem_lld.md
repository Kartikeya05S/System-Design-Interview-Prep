<div class="title-page">
<div class="title">Car Rental System</div>
<div class="subtitle">A Complete System Design — LLD + Scaling to a Fleet Platform</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

Car Rental sits in the middle of the LLD difficulty curve: a rich
domain with multiple entities, **Strategy + Observer** patterns
running together, and one classic concurrency requirement — don't
hand the same vehicle to two people.

# Part I — The Problem

## Chapter 1 — What car rental does

```text
1. Customer browses available cars.
2. Reserves for dates A → B at pickup location.
3. Picks up on day A.
4. Drives.
5. Returns on day B (or B') — possibly at a different location.
6. Pays the fare (base + late fee).
```

The hard parts:
- Don't double-book.
- One-way rentals (pick at A, return at B).
- Pluggable pricing.

## Chapter 2 — Requirements

### Functional
- Vehicles of multiple **types** at multiple **locations**.
- **Reserve** vehicle for date range; pickup; return.
- **One-way rentals** allowed.
- **Pluggable pricing** (standard, weekend, corporate).
- **Events** fire to observers (audit, notifications).

### Non-functional
- No double-booking.
- Two plug-in axes (pricing + events).

### Out of scope
- Future-availability search (covered in scale-up).
- Vehicle telematics / GPS.

## Chapter 3 — One sentence

> *"Strategy for pricing + Observer for events + `synchronized
> makeReservation` for atomic claim; one-way rentals move the
> vehicle to the return location."*

# Part II — Low-Level Design

## Chapter 4 — The class diagram

```text
   ┌────────────┐ owns N ┌────────────┐
   │  Location  │───────▶│  Vehicle   │
   └─────┬──────┘        └────────────┘
         │ findAvailable(type)
         ▼
   ┌─────────────────────────────────────┐    notifies     ┌──────────────────┐
   │           RentalService             │ ───────────────▶│ RentalObserver(s)│
   │  makeReservation(...) (synchronized)│                 │  Logging/Email   │
   │  pickupVehicle(id)                  │                 └──────────────────┘
   │  returnVehicle(id)                  │
   │  PricingStrategy injected           │
   └─────────────────────────────────────┘
```

## Chapter 5 — The two patterns

**Strategy + Observer** live on **independent** axes:

```java
public class RentalService {
    private PricingStrategy pricingStrategy;
    private final List<RentalObserver> observers = new ArrayList<>();

    public synchronized Reservation makeReservation(Customer customer,
            VehicleType type, Location pickup, Location returnLoc,
            LocalDate start, LocalDate end, List<Equipment> equipment) {

        Vehicle available = pickup.findAvailable(type);
        if (available == null) throw new IllegalStateException("None available");

        available.setStatus(VehicleStatus.RESERVED);
        Reservation r = new Reservation(genId(), customer, type, pickup, returnLoc,
                                         start, end, equipment);
        r.setAssignedVehicle(available);

        notifyObservers(o -> o.onReservationCreated(r));
        return r;
    }
}
```

**Three details:**

1. **`synchronized makeReservation`** for atomic claim.
2. **`notifyObservers`** — not `notifyAll` (which shadows
   `Object.notifyAll`). Senior detail.
3. **`Status.RESERVED` flip** is the claim — concurrent requests
   see it as not available.

## Chapter 6 — Lifecycle + pricing

```text
   makeReservation ──▶ ACTIVE ──── pickup ────▶ PICKED_UP ─── return ───▶ COMPLETED
                          │
                          └── cancel ──▶ CANCELLED
```

State guards in service methods (could use State pattern for big
state machines; for 3 states, inline guards are fine).

```java
class StandardPricingStrategy implements PricingStrategy {
    public double calculate(Reservation r) {
        long days = days(r.startDate(), actualReturnDateOr(r.endDate()));
        return ratePerDay(r.type()) * days
             + lateFeePerDay * lateDays(r)
             + equipmentTotal(r);
    }
}
```

Weekend variant = new strategy. Corporate discount = strategy that
wraps another (Decorator).

## Chapter 7 — One-way rental: move the vehicle

```java
public synchronized void returnVehicle(String id, LocalDate actualReturn) {
    Reservation r = getReservation(id);
    r.setActualReturnDate(actualReturn);
    r.setTotalCost(pricingStrategy.calculate(r));
    r.setStatus(ReservationStatus.COMPLETED);

    Vehicle v = r.getAssignedVehicle();
    v.setStatus(VehicleStatus.AVAILABLE);
    r.getPickupLocation().removeVehicle(v);
    r.getReturnLocation().addVehicle(v);
    v.setCurrentLocation(r.getReturnLocation());
    notifyObservers(o -> o.onVehicleReturned(r));
}
```

At fleet scale, this becomes a **rebalancing problem** —
vehicles accumulate at airports / city centers; trucks move them
overnight.

## Chapter 8 — Tests

| Scenario | Assertion |
|---|---|
| Reserve | Vehicle status RESERVED; reservation ACTIVE |
| Two simultaneous for same type | One succeeds; other throws |
| Pickup | Vehicle RENTED |
| Return at different location | Vehicle now at return location |
| Late return | Late fee applied |
| Notify observers | Each event fires |

## Chapter 9 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| `synchronized makeReservation` | No double-booking | Cross-location contention |
| Strategy for pricing | New rates without service change | One interface |
| Observer for events | Decoupled side effects | Synchronous notify can stall |
| One-way move | Real-world | Rebalancing problem deferred |

# Part III — Scaling to a Fleet Platform

## Chapter 10 — From one branch to Hertz

Hertz / Enterprise — thousands of locations, hundreds of thousands
of vehicles, online + counter bookings, dynamic pricing.

### 10.1 Architecture

```text
                  ┌──────────────┐
   client ─CDN──▶ │ Catalog API  │  (search, prices, cached)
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
```

### 10.2 The interesting problems

**Future-availability search.** "Show me a Toyota Camry in Boston
for next Wed–Fri." Calendar query against all reservations on
matching vehicles. Two structures:
- **Per-(location, vehicle-type) bitmap** by half-day buckets — for
  listing ("yes, 3 available").
- **Per-vehicle calendar** — for booking a specific car.

**Don't-double-book at scale.** Same lesson: atomic CAS on
`(vehicle_id, time_range)`. Postgres has `EXCLUDE USING gist
(...)` for overlap exclusion.

**One-way rentals + rebalancing.** Rebalancing planner reads
the reservation event stream; predicts shortfalls; suggests
overnight transports. Routing problem solved approximately.

**Counter check-in mid-trip changes.** Upgrade from compact to
SUV at the counter: release old reservation + acquire new
**atomically** (Saga).

## Chapter 11 — Wrap-up

**What survives**: Strategy + Observer + the atomic claim
discipline. At scale, the claim moves to a DB constraint;
events flow over Kafka.

## Chapter 12 — Revision card

<div class="revision" markdown="1">

**Revision card — Car Rental**

**LLD**
- **Strategy** for pricing; **Observer** for events; independent
  axes.
- `synchronized makeReservation` for atomic claim.
- **One-way rentals** move the vehicle.
- Don't name your observer-notify `notifyAll` (shadows
  `Object.notifyAll`).

**Scale-up (fleet platform)**
- **Per-type bitmap** for listing; **per-vehicle calendar** for
  booking.
- **DB-level non-overlap constraint** prevents double-booking.
- **Rebalancing planner** reads CDC events.
- **Upgrades = saga** (release old + acquire new).

**Hard part**: atomic claim under concurrent reservations.

</div>

## Chapter 13 — Elevator pitch

> *"Strategy for pricing + Observer for events on independent
> axes; `synchronized makeReservation` for atomic claim;
> one-way rentals move the vehicle. At fleet scale, per-type
> bitmaps for listing + per-vehicle calendars for booking; DB
> non-overlap constraint prevents double-booking; rebalancing
> planner reads CDC; upgrades are sagas."*
