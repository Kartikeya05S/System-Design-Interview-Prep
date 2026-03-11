# Car Rental System — LLD Walkthrough

---

## Step 1: Start with what we're building

Before jumping into classes, look at a real rental scenario:

```
Alice walks into Airport Hub:
  → "I need an SUV for March 10-15, with GPS and Insurance"
  → System finds SUV KA-01-1234, marks it RESERVED
  → March 10: Alice picks up the car → RENTED
  → March 15: Alice returns it → bill = $525.00 → car is AVAILABLE again

Bob wants a one-way rental:
  → Picks up Economy from Airport, returns at Downtown
  → After return, the car is now in Downtown's inventory
```

Ask yourself — **what entities do you see?**

Vehicle, Customer, Location, Reservation, Equipment.

**What lifecycle does a vehicle go through?**

```
 AVAILABLE ──reserve──→ RESERVED ──pickup──→ RENTED ──return──→ AVAILABLE
     ↑                                                            │
     └──────────────── maintenance ←── UNDER_MAINTENANCE ←────────┘
```

**What varies independently from the core logic?**
- Pricing rules (standard vs weekend vs seasonal)
- Notification targets (logging, email, dashboard)

This gives us our first design clues.

---

## Step 2: Model the Data — Enums and Entities

### Vehicle Type — enum with daily rates baked in

Instead of a separate rate table, embed the rate in the enum:

```java
enum VehicleType {
    ECONOMY("Economy", 30.0),
    SUV("SUV", 70.0),
    LUXURY("Luxury", 120.0),
    VAN("Van", 80.0);

    private final String displayName;
    private final double dailyRate;
}
```

**Why bake the rate into the enum?** Keeps it self-contained for an interview. In production, rates would come from a database.

### Equipment — same pattern

```java
enum Equipment {
    GPS("GPS Navigation", 10.0),
    CHILD_SEAT("Child Seat", 8.0),
    INSURANCE("Insurance", 25.0);
}
```

### Vehicle — the entity that moves through the lifecycle

```java
class Vehicle {
    private final String id;
    private final String licensePlate;
    private final VehicleType type;
    private VehicleStatus status;        // ← changes through lifecycle
    private Location currentLocation;    // ← changes on one-way return
}
```

### Reservation — links everything together

```java
class Reservation {
    private final Customer customer;
    private final VehicleType vehicleType;
    private final Location pickupLocation;
    private final Location returnLocation;   // ← can differ from pickup (one-way)
    private final LocalDate startDate, endDate;
    private final List<Equipment> equipment;
    private Vehicle assignedVehicle;         // ← set at reservation time
    private LocalDate actualReturnDate;      // ← set at return (may be late)
    private double totalCost;                // ← calculated at return
}
```

---

## Step 3: Location — the Vehicle Inventory

Here's a question worth thinking about: **where do vehicles live?**

A vehicle isn't floating in space — it's parked at a Location. The Location is the physical place that manages an inventory of cars.

```java
class Location {
    private final Map<String, Vehicle> vehicles;  // ConcurrentHashMap

    synchronized Vehicle findAvailable(VehicleType type) {
        return vehicles.values().stream()
            .filter(v -> v.getType() == type && v.getStatus() == AVAILABLE)
            .findFirst().orElse(null);
    }
}
```

**Why `synchronized` on findAvailable?** Two threads could call this simultaneously. Without synchronization, both could see the same vehicle as "available" and try to reserve it. We'll see how this connects to double-booking prevention shortly.

**One-way rentals** — when a customer picks up at Airport and returns at Downtown, the vehicle physically moves:

```java
// Inside returnVehicle():
pickupLocation.removeVehicle(vehicle);
returnLocation.addVehicle(vehicle);
vehicle.setCurrentLocation(returnLocation);
```

---

## Step 4: The Pricing Problem — Strategy Pattern

The pricing formula looks simple:

```
vehicleCost   = dailyRate × days
equipmentCost = sum(equipment.dailyRate) × days
lateFee       = dailyRate × lateDays × 1.5  (if returned after endDate)
total         = vehicleCost + equipmentCost + lateFee
```

**Problem:** The pricing **varies**:

| Strategy | Weekday rate | Weekend rate | Late multiplier |
|---|---|---|---|
| Standard | 1.0x | 1.0x | 1.5x |
| Weekend | 1.0x | 1.25x | 1.5x |
| (future) Seasonal | varies | varies | 2.0x |

**Naive approach:** Put `if (isWeekend)` checks inside a single method:

```java
// DON'T do this
double calculate(Reservation r) {
    if (strategy == WEEKEND) { ... weekend logic ... }
    else if (strategy == SEASONAL) { ... seasonal logic ... }
    // every new pricing model = modify this method = violates Open/Closed
}
```

**Better approach — Strategy Pattern:**

```
   PricingStrategy (interface)
       │  calculate(Reservation) → double
       │
       ├── StandardPricingStrategy    ← flat daily rate + equipment + late fees
       └── WeekendPricingStrategy     ← 1.25x on Sat/Sun + same equipment/late fees
```

Standard pricing:

```java
class StandardPricingStrategy implements PricingStrategy {
    public double calculate(Reservation r) {
        long days = r.getPlannedDays();
        double vehicleCost  = r.getVehicleType().getDailyRate() * days;
        double equipmentCost = r.getEquipment().stream()
                .mapToDouble(e -> e.getDailyRate() * days).sum();
        double lateFee = computeLateFee(r);
        return vehicleCost + equipmentCost + lateFee;
    }
}
```

Weekend pricing **overrides only what's different** — weekday/weekend split:

```java
class WeekendPricingStrategy implements PricingStrategy {
    public double calculate(Reservation r) {
        // Count weekdays vs weekends in the date range
        // weekdays × rate  +  weekends × rate × 1.25
        // + equipment + late fees (same formula)
    }
}
```

The service doesn't care which strategy is active:

```java
double cost = pricingStrategy.calculate(reservation);
```

**Switching at runtime is one line:**

```java
service.setPricingStrategy(new WeekendPricingStrategy());
```

**Key insight:** The service code never changes when pricing rules change. New pricing model? Write one new class. That's it.

---

## Step 5: The Notification Problem — Observer Pattern

When a reservation is created, a vehicle is picked up, or returned, multiple things might need to happen — log the event, send an email, update a dashboard.

**Naive approach:** Hard-code all of it in RentalService:

```java
// DON'T do this
void makeReservation(...) {
    // ... reservation logic ...
    System.out.println("Reservation created");    // logging
    emailService.send("Confirmation...");          // email
    dashboard.update(stats);                       // analytics
    // adding a new notification = modifying this method
}
```

**Better approach — Observer Pattern:**

```
   RentalObserver (interface)
       │  onReservationCreated(Reservation)
       │  onVehiclePickedUp(Reservation)
       │  onVehicleReturned(Reservation)
       │
       ├── LoggingObserver       ← prints to console
       ├── EmailObserver         ← (future) sends email
       └── DashboardObserver     ← (future) updates metrics
```

RentalService just maintains a list and notifies:

```java
private final List<RentalObserver> observers;

void addObserver(RentalObserver o) { observers.add(o); }

// After any operation:
observers.forEach(o -> o.onReservationCreated(reservation));
```

**Why is this better?** Adding email notifications = write `EmailObserver` + one `addObserver()` call. Zero changes to RentalService. Zero changes to LoggingObserver.

---

## Step 6: The Orchestrator — RentalService

This is the heart. Three synchronized methods that prevent double-booking.

### `makeReservation()` — find vehicle, claim it, notify

```java
synchronized Reservation makeReservation(Customer customer, VehicleType type,
        Location pickup, Location returnLoc, LocalDate start, LocalDate end,
        List<Equipment> equipment) {

    Vehicle available = pickup.findAvailable(type);
    if (available == null) throw new IllegalStateException("No " + type + " available");

    available.setStatus(VehicleStatus.RESERVED);    // ← atomically claimed

    Reservation r = new Reservation(id, customer, type, pickup, returnLoc, start, end, equipment);
    r.setAssignedVehicle(available);
    reservations.put(r.getId(), r);

    notifyAll(o -> o.onReservationCreated(r));
    return r;
}
```

### `pickupVehicle()` — validate and transition

```
1. Find reservation by ID
2. Validate status == ACTIVE (can't pick up twice)
3. Vehicle: RESERVED → RENTED
4. Reservation: ACTIVE → PICKED_UP
5. Notify observers
```

### `returnVehicle()` — calculate, transition, relocate

```
1. Find reservation by ID
2. Validate status == PICKED_UP
3. Set actual return date (may be after endDate → late!)
4. Calculate cost via pricing strategy
5. Vehicle: RENTED → AVAILABLE
6. Move vehicle: pickup location → return location (one-way!)
7. Notify observers
```

### How double-booking is prevented:

```
Thread A: reserve last SUV       Thread B: reserve last SUV
    │                                 │
    ▼                                 ▼
  synchronized(this) {              BLOCKED (waiting for lock)
    findAvailable → V1                │
    V1.status = RESERVED              │
  } ← lock released                  │
                                      ▼
                                    synchronized(this) {
                                      findAvailable → null (V1 is RESERVED)
                                      throw "No SUV available" ✗
                                    }
```

The `synchronized` block ensures find + reserve is atomic. Thread B sees no available vehicles because Thread A already claimed V1.

---

## Step 7: How it all connects

```
Alice: "I need an SUV from Airport, returning Downtown, with GPS"
                │
                ▼
┌────────────────────────────────────────────────┐
│  RentalService.makeReservation()               │
│                                                │
│  1. airport.findAvailable(SUV)                 │──→ Vehicle KA-01-1234
│  2. KA-01-1234.setStatus(RESERVED)             │
│  3. Create Reservation RES-1                   │
│  4. Notify observers                           │──→ [NOTIFY] RES-1 created
└────────────────────────────────────────────────┘
                │
                ▼  (March 10 — pickup)
┌────────────────────────────────────────────────┐
│  RentalService.pickupVehicle("RES-1")          │
│                                                │
│  1. KA-01-1234.status = RENTED                 │
│  2. RES-1.status = PICKED_UP                   │
│  3. Notify observers                           │──→ [NOTIFY] Vehicle picked up
└────────────────────────────────────────────────┘
                │
                ▼  (March 15 — return)
┌────────────────────────────────────────────────┐
│  RentalService.returnVehicle("RES-1", Mar 15)  │
│                                                │
│  1. pricingStrategy.calculate(RES-1)           │──→ $525.00
│  2. KA-01-1234.status = AVAILABLE              │
│  3. airport.remove(KA-01-1234)                 │
│     downtown.add(KA-01-1234)                   │──→ one-way handled!
│  4. Notify observers                           │──→ [NOTIFY] Returned, $525
└────────────────────────────────────────────────┘
```

Walk through the cost: 5 days × ($70 SUV + $10 GPS + $25 Insurance) = 5 × $105 = **$525.00**

Walk through a late return: Alice rents LUXURY for 3 days, returns 2 days late:

```
vehicleCost   = $120 × 3 days              = $360
equipmentCost = $8 (child seat) × 3 days   =  $24
lateFee       = $120 × 2 days × 1.5x       = $360
──────────────────────────────────────────────────
total                                       = $744
```

---

## Summary: The 3 patterns and WHY

| Pattern | Problem it solves | Where |
|---|---|---|
| **Strategy** | Pricing rules vary; must be swappable without touching the service | `PricingStrategy` → `Standard` / `Weekend` |
| **Observer** | Multiple systems react to rental events; avoid coupling service to notification logic | `RentalObserver` → `LoggingObserver` |
| **State Machine** | Vehicle moves through a strict lifecycle; invalid transitions rejected | `VehicleStatus` enum + validation in service |

## The mental model to reach this design

1. **What are the nouns?** → Vehicle, Customer, Location, Reservation → Entity classes
2. **What lifecycle do objects go through?** → Available → Reserved → Rented → Available → State machine
3. **What varies independently?** → Pricing logic → Strategy Pattern
4. **Who needs to know when things happen?** → Logging, email, etc. → Observer Pattern
5. **What can go wrong concurrently?** → Double-booking the last car → synchronized blocks

---

## File Structure

```
Design Car Rental System/
├── VehicleType.java              ← enum with daily rates
├── VehicleStatus.java            ← enum: Available, Reserved, Rented, UnderMaintenance
├── Vehicle.java                  ← entity: plate, type, status, location
├── Equipment.java                ← enum: GPS, ChildSeat, Insurance with daily rates
├── Customer.java                 ← entity: id, name, email, license
├── Location.java                 ← vehicle inventory (thread-safe)
├── ReservationStatus.java        ← enum: Active, PickedUp, Completed, Cancelled
├── Reservation.java              ← links customer, vehicle, locations, dates, equipment
├── PricingStrategy.java          ← strategy interface
├── StandardPricingStrategy.java  ← flat rate + equipment + late fees
├── WeekendPricingStrategy.java   ← weekend surcharge variant
├── RentalObserver.java           ← observer interface (3 lifecycle events)
├── LoggingObserver.java          ← concrete observer: console logging
├── RentalService.java            ← synchronized orchestrator: reserve, pickup, return
└── CarRentalSystemDemo.java      ← demo covering all scenarios
```
