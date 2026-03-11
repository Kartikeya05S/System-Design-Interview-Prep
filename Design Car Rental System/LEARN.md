# Car Rental System — How to Never Forget It

---

## The One Sentence

**A customer reserves a vehicle at a location, picks it up, returns it (maybe late, maybe elsewhere), and pays a bill.**

That's the entire system. Every class exists to serve that sentence.

---

## Start from Real Life — Not Code

Close your eyes and imagine walking into an **airport car rental counter**. What do you see?

1. **A board showing car types** — Economy $30/day, SUV $70/day, Luxury $120/day
2. **A parking lot full of cars** — each car has a plate, a type, and a status sticker (available/reserved/rented)
3. **A counter agent** — takes your name, checks what's available, hands you a key
4. **A receipt** — shows days, car type, add-ons (GPS, insurance), and total

That's it. That's your class diagram.

```
The board         → VehicleType enum (carries its own daily rate)
The parking lot   → Location (holds a Map of Vehicles)
Each car          → Vehicle (has type, status, current location)
You               → Customer
The receipt       → Reservation (links everything together)
The counter agent → RentalService (the only class that DOES things)
```

**Memory hook:** Walk through the airport counter scene in your head. Each thing you "see" maps to exactly one class.

---

## The Only Lifecycle You Need to Remember

A vehicle goes through exactly **4 states**. Draw this on a napkin:

```
AVAILABLE → RESERVED → RENTED → AVAILABLE (loop)
```

That's it. Three transitions, three methods in RentalService:

```
makeReservation()  →  AVAILABLE to RESERVED
pickupVehicle()    →  RESERVED to RENTED
returnVehicle()    →  RENTED to AVAILABLE
```

**Every method in RentalService maps to one arrow in the lifecycle.** If someone asks "what methods does RentalService have?" — just trace the arrows.

---

## The Three Patterns — Remember by Asking Three Questions

You don't need to memorize "use Strategy here, Observer there." Instead, ask yourself three questions about ANY LLD problem. The pattern falls out naturally.

### Question 1: "What VARIES independently from the core logic?"

Pricing. Today it's flat rate. Tomorrow it's weekend surcharge. Next month it's seasonal.

The core flow (reserve → pickup → return) doesn't change. Only the **pricing formula** changes.

→ **Strategy Pattern.** Extract the thing that varies into an interface.

```java
interface PricingStrategy {
    double calculate(Reservation r);
}
```

Now `RentalService` just calls `pricingStrategy.calculate(r)`. It doesn't know or care which formula runs. You can swap it with one line:

```java
service.setPricingStrategy(new WeekendPricingStrategy());
```

**Memory hook:** "What changes without the rest changing?" → Strategy.

---

### Question 2: "Who needs to KNOW when something happens?"

When a reservation is created → log it, email the customer, update dashboard.
When a vehicle is returned → log it, send receipt, alert manager.

But RentalService shouldn't know about emails, dashboards, or managers. It just does rentals.

→ **Observer Pattern.** Let interested parties subscribe.

```java
interface RentalObserver {
    void onReservationCreated(Reservation r);
    void onVehiclePickedUp(Reservation r);
    void onVehicleReturned(Reservation r);
}
```

RentalService keeps a `List<RentalObserver>` and calls them after each operation. Adding email notifications later? Write one class, register it. Done.

**Memory hook:** "Who else cares when X happens?" → Observer.

---

### Question 3: "What can go WRONG with two users at the same time?"

Two customers try to reserve the last SUV simultaneously. Without protection:

```
Thread A: findAvailable(SUV) → V1 ✓
Thread B: findAvailable(SUV) → V1 ✓   ← SAME CAR!
Thread A: V1.status = RESERVED
Thread B: V1.status = RESERVED         ← DOUBLE BOOKING
```

Fix: wrap find + reserve in a `synchronized` block so they're **atomic**:

```java
synchronized Reservation makeReservation(...) {
    Vehicle v = location.findAvailable(type);  // find
    v.setStatus(RESERVED);                      // claim
    // no gap between find and claim = no double booking
}
```

**Memory hook:** "Find it and claim it must happen as ONE step." → synchronized.

---

## The Reservation — The Glue Class

If you forget everything else, remember that `Reservation` is the **receipt** that links everything:

```
Reservation
  ├── who?     → Customer
  ├── what?    → VehicleType + assigned Vehicle
  ├── where?   → pickup Location + return Location (can differ!)
  ├── when?    → startDate, endDate, actualReturnDate
  ├── extras?  → List<Equipment> (GPS, Insurance, Child Seat)
  ├── status?  → ACTIVE → PICKED_UP → COMPLETED
  └── cost?    → totalCost (calculated at return time)
```

**One-way rental?** pickupLocation != returnLocation. At return, the vehicle physically moves:

```java
pickupLocation.removeVehicle(vehicle);
returnLocation.addVehicle(vehicle);
```

**Late return?** actualReturnDate > endDate. The pricing strategy sees this and adds `lateDays × rate × 1.5`.

---

## The Pricing Formula — Just Arithmetic

Don't memorize it. Derive it.

**What are you paying for?**
1. The car → `vehicleType.dailyRate × days`
2. The extras → `sum(equipment.dailyRate) × days`
3. Your lateness → `dailyRate × lateDays × 1.5`

```
total = car + extras + penalty
```

Weekend pricing changes only ONE thing: weekend days cost 1.25x. Everything else stays the same. That's why it's a separate strategy — it overrides one piece of the formula.

---

## How to Reproduce This in an Interview (5 steps)

If you blank out, just do this:

```
1. List the NOUNS
   → Vehicle, Customer, Location, Reservation, Equipment
   → These become your classes and enums

2. Draw the LIFECYCLE
   → Available → Reserved → Rented → Available
   → Each arrow = one method in your service

3. Ask "what VARIES?"
   → Pricing → Strategy Pattern

4. Ask "who needs to KNOW?"
   → Logging, email → Observer Pattern

5. Ask "what breaks with CONCURRENCY?"
   → Double booking → synchronized
```

That's the whole system. Five steps, and you can rebuild it from scratch on a whiteboard.

---

## Quick-fire: If the Interviewer Asks...

| Question | Answer |
|---|---|
| "How do you handle one-way rentals?" | Reservation has separate pickup/return locations. On return, vehicle moves from one to the other. |
| "How do you prevent double booking?" | `synchronized` on makeReservation — find + claim is atomic. |
| "How do you add a new pricing model?" | Implement `PricingStrategy` interface. One new class, zero changes elsewhere. |
| "How do you handle late returns?" | Pricing strategy checks `actualReturnDate > endDate`, charges `1.5x × lateDays`. |
| "How do you add email notifications?" | Implement `RentalObserver`, call `service.addObserver(new EmailObserver())`. |
| "Where does the vehicle inventory live?" | `Location` — it holds a `ConcurrentHashMap<String, Vehicle>`. |
| "What if we need weekend pricing?" | `service.setPricingStrategy(new WeekendPricingStrategy())` — one line swap. |
