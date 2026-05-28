# Parking Lot

The hello-world of LLD interviews. Multi-floor, multi-vehicle, pluggable
pricing — and exactly one hard part: two cars must never get the same spot.

## Requirements

- A lot with **multiple floors**, each with **spots of different sizes**
  (small/medium/large).
- **Vehicle types**: bike, car, truck. Each needs a compatible spot.
- **Enter** issues a ticket; **exit** charges a fee.
- **Pluggable pricing** — flat rate, time-based, vehicle-type-based.

## The hard part

`enter()` must atomically **find a free compatible spot and mark it taken**.
If two arrivals race, they cannot get the same spot. This is the single
property that decides the design.

## Design

| Class | Role |
|---|---|
| `Vehicle` (+ `VehicleType`) | A car/bike/truck with a plate. |
| `ParkingSpot` (+ `SpotSize`) | A spot on a floor, holds at most one vehicle. |
| `ParkingFloor` | Owns spots; can find an available one matching a size. |
| `ParkingLot` | Owns floors; orchestrates `parkVehicle` across floors. |
| `ParkingTicket` | Issued on entry; closed on exit with the fee. |
| `PricingStrategy` (+ `FlatRatePricing`, `VehicleTypePricing`) | Computes the fee. **Strategy pattern.** |
| `ParkingService` | The façade callers use. Holds active tickets; delegates to lot. |

<pre class="diagram">
   ┌────────────────┐ owns ┌────────────────┐ owns ┌────────────────┐
   │  ParkingLot    │─────▶│  ParkingFloor  │─────▶│  ParkingSpot   │
   └────────────────┘      └────────────────┘      └────────────────┘
            ▲                                              │
            │ uses                                         │ park(vehicle)
   ┌────────────────┐                                      ▼
   │ParkingService  │ ──▶ PricingStrategy            ┌─────────────┐
   └────────────────┘                                │   Vehicle   │
                                                     └─────────────┘
</pre>

## Pattern: Strategy for pricing

Pricing changes constantly — weekend rates, EV-only spots, peak-hour
surcharges. Encode each rule as a `PricingStrategy`:

```java
interface PricingStrategy {
    double calculateFee(Vehicle vehicle, Duration parkedDuration);
}
```

Two existing implementations: `FlatRatePricing`, `VehicleTypePricing`. A
"weekend surcharge" version is one new class — nothing else changes.

## Key code

The repo's `ParkingLot.parkVehicle` is the critical-section pattern:

```java
public synchronized ParkingTicket parkVehicle(Vehicle vehicle) {
    SpotSize requiredSize = getRequiredSize(vehicle.getType());
    for (ParkingFloor floor : floors) {
        ParkingSpot spot = floor.findAvailableSpot(requiredSize);
        if (spot != null) {
            spot.park(vehicle);
            floor.markOccupied(spot);
            return new ParkingTicket(vehicle, spot, floor.getFloorNumber(),
                                     LocalDateTime.now());
        }
    }
    return null;     // lot full
}
```

The whole `findAvailableSpot → park → markOccupied → issueTicket` chain is
**one critical section**. Without `synchronized`, two threads can both call
`findAvailableSpot` and walk away with the same `ParkingSpot` object.

`ParkingService.exit` releases the spot symmetrically; it holds a
`ConcurrentHashMap<ticketId, ParkingTicket>` because exits are independent
and don't interfere with each other.

## Concurrency: per-floor vs per-lot lock

A single lot-wide `synchronized` serializes every entry across every floor.
For high-traffic lots, **a per-floor lock** is the natural refinement:

```java
public ParkingTicket parkVehicle(Vehicle vehicle) {
    for (ParkingFloor floor : floors) {
        ParkingTicket t = floor.tryPark(vehicle);   // synchronized within floor
        if (t != null) return t;
    }
    return null;
}
```

Now two cars on different floors enter in parallel. The cost: each floor
keeps its own state and lock. For an interview, mentioning this evolution
is the right level of depth — implementing it is overkill if not asked.

## What "10/10 simple" leaves out (deliberately)

A real parking SaaS would also have: reservations, license-plate readers,
EV charging integration, valet pre-booking, dynamic pricing tied to
occupancy, multi-property tenancy. **For an LLD interview, these are
extensions to mention — not parts of the answer.** Keep the design tight
around the two real ideas: a clean spot/floor model and an atomic
park-and-issue.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Lot-wide `synchronized` | Simple, correct | Cross-floor contention |
| Strategy for pricing | New rates with no changes elsewhere | One more interface |
| Ticket as a returned value (not a queue) | Stateless API | Caller must hold the ticket id |

<div class="revision" markdown="1">

**Revision card — Parking Lot**

- The **whole find-and-claim** is one critical section. `synchronized` on
  `parkVehicle` (or a per-floor lock).
- **Strategy** for pricing — interview gold for "how would you add a new
  rate?".
- Don't invent reservations, dynamic pricing, or LPR sensors. Mention as
  extensions, then keep the core tight.

</div>
