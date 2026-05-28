# Car Rental System

Car Rental sits in the middle of the LLD difficulty curve: a rich domain
model with multiple entities, two natural design patterns running together
(**Strategy + Observer**), and one classic concurrency requirement (don't
hand the same vehicle to two people). The repo's `RentalService` is the
template.

## Requirements

- Vehicles of multiple **types** (sedan, SUV, truck) at multiple **locations**.
- Customers **reserve** a vehicle for a date range; later **pick it up** and
  **return** it.
- **One-way rentals** allowed — pick up at A, return at B.
- **Pricing** depends on type, duration, and a possible late-fee.
- **Events** (created, picked up, returned) should fire to interested
  observers (audit log, email notifications).

## The hard part

- Don't double-book: when a customer requests an SUV at JFK, the vehicle
  must be **atomically claimed**.
- Multiple **plug-in axes**: pricing varies (weekend rate, corporate), and
  observers vary (logging, emails). Both need to be open for extension.

## Design

| Class | Role |
|---|---|
| `Vehicle`, `VehicleType`, `VehicleStatus` | One car; AVAILABLE / RESERVED / RENTED. |
| `Location` | Owns a list of vehicles; `findAvailable(type)`. |
| `Customer` | Renter. |
| `Equipment` | Optional add-ons (GPS, child seat). |
| `Reservation`, `ReservationStatus` | One booking + its lifecycle. |
| `PricingStrategy` (+ `StandardPricingStrategy`) | How a reservation is priced. **Strategy.** |
| `RentalObserver` (+ `LoggingObserver`) | Hooks for events. **Observer.** |
| `RentalService` | The orchestrator. |

<pre class="diagram">
   ┌────────────┐ owns N ┌────────────┐
   │  Location  │───────▶│  Vehicle   │
   └─────┬──────┘        └────────────┘
         │ findAvailable(type)
         ▼
   ┌─────────────────────────────────────┐    notifies     ┌──────────────────┐
   │           RentalService             │ ───────────────▶│ RentalObserver(s)│
   │  makeReservation(customer, type,    │                 │  LoggingObserver │
   │      pickup, return, dates, eq.)    │                 │   EmailObserver  │
   │  pickupVehicle(id), returnVehicle(id)│                └──────────────────┘
   │  PricingStrategy injected           │
   └─────────────────────────────────────┘
</pre>

## Pattern: Strategy + Observer

Two **independent** plug-points. They don't compete; they live on different
axes.

```java
class RentalService {
    private PricingStrategy pricingStrategy;
    private final List<RentalObserver> observers = new ArrayList<>();

    public synchronized Reservation makeReservation(...) {
        Vehicle available = pickup.findAvailable(type);
        if (available == null) throw new IllegalStateException("none available");
        available.setStatus(VehicleStatus.RESERVED);
        Reservation r = new Reservation(...);
        r.setAssignedVehicle(available);
        reservations.put(r.getId(), r);
        notifyObservers(o -> o.onReservationCreated(r));
        return r;
    }
}
```

Swap pricing at runtime (`setPricingStrategy(new WeekendPricing())`); add an
observer for emails by registering it. Neither change touches the other.

## The concurrency rule

`makeReservation` is `synchronized`. The four lines — `findAvailable`,
`setStatus(RESERVED)`, build `Reservation`, put in map — are **one critical
section**. Without it, two simultaneous requests can both reserve the same
car. This is the same lesson as Parking Lot.

At higher scale you'd use a per-location lock (each location's vehicle list
is independent), but for one branch the service-wide synchronized is fine
and easy to defend.

## The reservation lifecycle

```text
   makeReservation ──▶ ACTIVE ──── pickup ────▶ PICKED_UP ─── return ───▶ COMPLETED
                          │
                          └── cancel ──▶ CANCELLED  (frees the vehicle)
```

Each transition is a small state guard in the service:

```java
public synchronized void pickupVehicle(String id) {
    Reservation r = getReservation(id);
    if (r.getStatus() != ReservationStatus.ACTIVE)
        throw new IllegalStateException("reservation not active");
    r.getAssignedVehicle().setStatus(VehicleStatus.RENTED);
    r.setStatus(ReservationStatus.PICKED_UP);
    notifyObservers(o -> o.onVehiclePickedUp(r));
}
```

You could push these guards into a full State pattern (see ATM) but a small
domain with three states is well-served by inline guards.

## One-way rentals

A nice domain twist: pick up at A, return at B. On `returnVehicle`, the
service moves the vehicle to the **return** location:

```java
vehicle.setStatus(VehicleStatus.AVAILABLE);
r.getPickupLocation().removeVehicle(vehicle);
r.getReturnLocation().addVehicle(vehicle);
vehicle.setCurrentLocation(r.getReturnLocation());
```

Simple at this scale; at fleet scale this becomes a **rebalancing
optimization** (move cars overnight so A doesn't run out and B doesn't
overflow).

## Pricing — the standard formula

```java
class StandardPricingStrategy implements PricingStrategy {
    public double calculate(Reservation r) {
        long days = days(r.startDate(), actualReturnDateOr(r.endDate()));
        double base = ratePerDay(r.type()) * days;
        long lateDays = lateDays(r);
        return base + lateFeePerDay * lateDays + equipmentTotal(r);
    }
}
```

A weekend variant is a new strategy that overrides `ratePerDay`; a corporate
discount is a strategy that wraps another and applies a discount factor
(Decorator-style, if you want to talk shop).

## Don't shadow `Object.notifyAll`

A small but real best-practice point: the helper that fans out to observers
should not be called `notifyAll` — that shadows `Object.notifyAll`, the
thread-wakeup method. Use `notifyObservers`:

```java
private void notifyObservers(Consumer<RentalObserver> event) {
    observers.forEach(event);
}
```

Interviewers spot this kind of detail.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| `synchronized makeReservation` | No double-booking | Cross-location contention |
| Strategy for pricing | New rates without service change | One interface |
| Observer for events | Side effects decoupled | Synchronous notify can stall service |
| One-way rentals built-in | Real-world; common ask | Rebalancing problem deferred |

<div class="revision" markdown="1">

**Revision card — Car Rental**

- **Strategy** for pricing; **Observer** for events; they live on different
  axes — both clean to extend.
- `makeReservation` is **synchronized**: find available + reserve + record =
  one critical section.
- One-way rentals move the vehicle to the **return** location on return.
- Don't name your observer-notify method `notifyAll` (shadows
  `Object.notifyAll`).

</div>
