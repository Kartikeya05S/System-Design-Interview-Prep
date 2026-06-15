# Part II — Low-Level Design

The LLD is one process matching riders to drivers using a synchronized
service. The repo's `Design Ride Sharing System/` folder is what
this chapter walks.

## Chapter 5 — The six-step playbook

1. **Scope.** One process. Riders, drivers (with status and
   location), trips (with state). Match nearest available driver.
   Compute fare on completion.
2. **Nouns.** `Rider`, `Driver`, `DriverStatus`, `Location`,
   `Trip`, `TripStatus`, `MatchingStrategy`, `PricingStrategy`,
   `RideService`.
3. **Behaviors.** `service.requestRide(rider, source, dest)`,
   `service.startTrip(trip)`, `service.endTrip(trip)`,
   `service.updateDriverLocation(driver, location)`.
4. **Pattern.** **Strategy ×2** (matching + pricing); **State**
   (trip lifecycle).
5. **API.** Above + `getNearbyDrivers`, `getTripStatus`.
6. **Hard part.** **No double-booking.** Two requests at the same
   millisecond cannot get the same driver.

## Chapter 6 — The class diagram

```text
                ┌───────────────────────────┐
                │ RideService               │
                │  drivers: Map<id, Driver> │
                │  trips: Map<id, Trip>     │
                │  matchingStrategy         │
                │  pricingStrategy          │
                │  ─────────────────         │
                │  registerDriver(d)         │
                │  requestRide(rider, ...)   │ ← synchronized
                │  startTrip(trip)           │
                │  endTrip(trip)             │
                └───┬───────────────────────┘
                    │
   ┌────────────────┼─────────────────────┐
   ▼                ▼                     ▼
┌────────┐  ┌────────────┐         ┌──────────┐
│ Rider  │  │ Driver     │         │ Trip     │
│ id     │  │ id, name   │         │ id       │
│ name   │  │ location   │         │ rider    │
└────────┘  │ status     │         │ driver   │
            └────────────┘         │ src, dest│
                                    │ status   │
                                    │ fare     │
                                    └──────────┘

         ┌───────────────────────┐
         │ MatchingStrategy      │ ← interface
         │  findDriver(location, │
         │   availableDrivers)   │
         └─────────┬─────────────┘
                   │
              NearestDriver (impl)

         ┌───────────────────────┐
         │ PricingStrategy       │
         │  calculateFare(dist)  │
         └─────────┬─────────────┘
                   │
              StandardPricing (impl)
```

**Reading the diagram.** Three entities + two pluggable strategies:

- **`Rider`**: minimal — id and name.
- **`Driver`**: id, name, **current location**, **status** (AVAILABLE,
  ON_TRIP, OFFLINE).
- **`Trip`**: rider, driver, source, destination, status, fare.
- **`MatchingStrategy`**: picks a driver. Pluggable (nearest by
  default; can be ETA-based, surge-aware, fairness-aware).
- **`PricingStrategy`**: computes fare. Pluggable (standard,
  weekend, surge multiplier).
- **`RideService`**: orchestrator with `synchronized requestRide`.

The signature pattern is **Strategy ×2 + State**. The signature
hard part is the atomic claim of a driver during matching.

## Chapter 7 — Code walkthrough

### 7.1 The entities

```java
public enum DriverStatus { AVAILABLE, ON_TRIP, OFFLINE }
public enum TripStatus { REQUESTED, ASSIGNED, IN_PROGRESS, COMPLETED, CANCELLED }

public class Location {
    private final double lat;
    private final double lng;
    public double distanceTo(Location other) { /* Haversine */ }
}

public class Driver {
    private final String id;
    private final String name;
    private Location currentLocation;
    private DriverStatus status;
    // ...
}

public class Trip {
    private final String id;
    private final Rider rider;
    private final Location source;
    private final Location destination;
    private Driver driver;
    private TripStatus status;
    private double fare;
    // ...
}
```

**Three observations:**

1. **`DriverStatus` and `TripStatus` are enums** — clean
   exhaustive switches; can't get into illegal states.
2. **`distanceTo` uses Haversine** for great-circle distance on a
   sphere. For local matching, simple Euclidean is good enough.
3. **`Trip.driver`** is `null` until assignment. Acceptable; we
   check for nullness in transitions.

### 7.2 The `MatchingStrategy`

```java
public interface MatchingStrategy {
    Driver findDriver(Location pickup, List<Driver> availableDrivers);
}

public class NearestDriverMatchingStrategy implements MatchingStrategy {
    public Driver findDriver(Location pickup, List<Driver> drivers) {
        Driver nearest = null;
        double bestDistance = Double.MAX_VALUE;
        for (Driver d : drivers) {
            double dist = d.getCurrentLocation().distanceTo(pickup);
            if (dist < bestDistance) {
                bestDistance = dist;
                nearest = d;
            }
        }
        return nearest;
    }
}
```

Linear scan over available drivers. In LLD scale (one process,
few drivers), trivial. In HLD scale, we replace this with a
geo-indexed lookup.

### 7.3 The `requestRide` (the hot path)

```java
public synchronized Trip requestRide(Rider rider, Location source, Location dest) {
    List<Driver> available = drivers.values().stream()
        .filter(d -> d.getStatus() == DriverStatus.AVAILABLE)
        .toList();

    Driver driver = matchingStrategy.findDriver(source, available);
    if (driver == null) return null;  // no available driver

    // CLAIM atomically: change status BEFORE returning.
    driver.setStatus(DriverStatus.ON_TRIP);
    Trip trip = new Trip(generateId(), rider, source, dest);
    trip.setDriver(driver);
    trip.setStatus(TripStatus.ASSIGNED);
    trips.put(trip.getId(), trip);

    return trip;
}
```

**The whole method is `synchronized`.** This is the LLD's
solution to the double-booking problem:

- Two threads call `requestRide` simultaneously.
- Without `synchronized`, both can pick the same `available`
  driver.
- With `synchronized`, the second thread sees the driver's
  updated status (ON_TRIP) and picks a different one.

The LLD's atomic claim is `synchronized`. In HLD, this becomes
a Redis CAS or a database conditional update.

### 7.4 The state transitions

```java
public void startTrip(Trip trip) {
    if (trip.getStatus() != TripStatus.ASSIGNED) {
        throw new IllegalStateException("trip not assigned");
    }
    trip.setStatus(TripStatus.IN_PROGRESS);
}

public void endTrip(Trip trip) {
    if (trip.getStatus() != TripStatus.IN_PROGRESS) {
        throw new IllegalStateException("trip not in progress");
    }
    double dist = trip.getSource().distanceTo(trip.getDestination());
    double fare = pricingStrategy.calculateFare(dist);
    trip.setFare(fare);
    trip.setStatus(TripStatus.COMPLETED);
    trip.getDriver().setStatus(DriverStatus.AVAILABLE);
}
```

**Three things:**

1. **Each transition has a guard.** Can't end a trip that was
   never started.
2. **Driver is freed on completion.** The status flip is part of
   the transition.
3. **Fare is computed at end time** — distance × pricing strategy.

### 7.5 The pricing

```java
public class StandardPricingStrategy implements PricingStrategy {
    private final double baseFare;
    private final double perKm;

    public double calculateFare(double distanceKm) {
        return baseFare + perKm * distanceKm;
    }
}

public class SurgePricingStrategy implements PricingStrategy {
    private final PricingStrategy base;
    private final double multiplier;

    public double calculateFare(double distanceKm) {
        return base.calculateFare(distanceKm) * multiplier;
    }
}
```

`SurgePricingStrategy` wraps a base — Decorator-ish pattern.
Adding a "weekend rate" is another wrapping strategy.

## Chapter 8 — Concurrency

| Race | LLD fix | HLD equivalent |
|---|---|---|
| Two riders matching to same driver | `synchronized requestRide` | Redis CAS on driver status |
| Driver location update during match | `synchronized` includes the filter | Snapshot read from Redis geo-index |
| Trip state transition while another trip in flight | State guard + driver status check | Versioned optimistic locking |
| End trip and end trip again | Status guard | Idempotent end-trip handler |
| Driver goes OFFLINE during match | Filtered out by `AVAILABLE` predicate | Same |

The crucial invariant: **one driver, one active trip at any time**.
Enforced by:
1. The atomic status flip (LLD: `synchronized`; HLD: CAS).
2. The matching predicate ignoring non-AVAILABLE drivers.

## Chapter 9 — Testing

| Scenario | Assertion |
|---|---|
| Request when no drivers available | Returns null; no trip created |
| Two simultaneous requests | Different drivers assigned; no driver in two trips |
| Driver completes trip | Status flips back to AVAILABLE |
| End an already-completed trip | Throws IllegalStateException |
| Driver goes OFFLINE mid-trip | Trip remains; driver doesn't accept new ones |
| Concurrent location updates and matches | No race; matching always uses current locations |

## Chapter 10 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| `synchronized requestRide` | Simple, correct | Single bottleneck per process |
| Linear search of available drivers | Easy to read | O(n) per match; LLD only |
| State guards on transitions | Catches invalid flows | Slight code overhead |
| Strategy for pricing | New rate plans drop in | One more interface |
| Strategy for matching | Surge-aware matching is one new class | One more interface |

## Chapter 11 — Wrap-up

Five things on the whiteboard:

1. **Six classes.** Rider, Driver, Trip, Location, MatchingStrategy,
   PricingStrategy.
2. **Two strategies.** Matching (nearest, surge-aware) + Pricing
   (standard, surge).
3. **Three statuses.** Driver (AVAILABLE/ON_TRIP/OFFLINE); Trip
   (REQUESTED/ASSIGNED/IN_PROGRESS/COMPLETED/CANCELLED).
4. **`synchronized requestRide`** for atomic driver claim.
5. **Hard part:** no double-booking. Solved by `synchronized`.

The LLD survives to HLD with one change: `synchronized` becomes
a Redis CAS or a DB conditional update. The class diagram is
otherwise identical.
