# Car Rental System — UML Diagrams

---

## 1. Class Diagram

```
┌─────────────────────────────────┐      ┌──────────────────────────────┐
│         «enum»                  │      │         «enum»               │
│       VehicleType               │      │       VehicleStatus          │
├─────────────────────────────────┤      ├──────────────────────────────┤
│  ECONOMY("Economy", 30.0)      │      │  AVAILABLE                   │
│  COMPACT("Compact", 45.0)      │      │  RESERVED                    │
│  SUV("SUV", 70.0)              │      │  RENTED                      │
│  LUXURY("Luxury", 120.0)       │      │  UNDER_MAINTENANCE           │
│  VAN("Van", 80.0)              │      └──────────────────────────────┘
├─────────────────────────────────┤
│  + getDisplayName(): String     │      ┌──────────────────────────────┐
│  + getDailyRate(): double       │      │         «enum»               │
└─────────────────────────────────┘      │     ReservationStatus        │
                                         ├──────────────────────────────┤
┌─────────────────────────────────┐      │  ACTIVE                      │
│         «enum»                  │      │  PICKED_UP                   │
│        Equipment                │      │  COMPLETED                   │
├─────────────────────────────────┤      │  CANCELLED                   │
│  GPS("GPS Navigation", 10.0)   │      └──────────────────────────────┘
│  CHILD_SEAT("Child Seat", 8.0) │
│  INSURANCE("Insurance", 25.0)  │
├─────────────────────────────────┤
│  + getDisplayName(): String     │
│  + getDailyRate(): double       │
└─────────────────────────────────┘


┌──────────────────────────────────┐         ┌─────────────────────────────────┐
│           Customer               │         │            Vehicle              │
├──────────────────────────────────┤         ├─────────────────────────────────┤
│  - id: String                    │         │  - id: String                   │
│  - name: String                  │         │  - licensePlate: String         │
│  - email: String                 │         │  - type: VehicleType            │
│  - drivingLicense: String        │         │  - status: VehicleStatus        │
├──────────────────────────────────┤         │  - currentLocation: Location    │
│  + getId(): String               │         ├─────────────────────────────────┤
│  + getName(): String             │         │  + getId(): String              │
│  + getEmail(): String            │         │  + getLicensePlate(): String     │
│  + getDrivingLicense(): String   │         │  + getType(): VehicleType       │
└──────────────────────────────────┘         │  + getStatus(): VehicleStatus   │
                                             │  + setStatus(VehicleStatus)     │
                                             │  + setCurrentLocation(Location) │
                                             └────────────┬──────────────────┘
                                                          │ belongs to
                                                          ▼
┌──────────────────────────────────────────────────────────────────────────────┐
│                              Location                                        │
├──────────────────────────────────────────────────────────────────────────────┤
│  - id: String                                                                │
│  - name: String                                                              │
│  - address: String                                                           │
│  - vehicles: Map<String, Vehicle>     «ConcurrentHashMap»                    │
├──────────────────────────────────────────────────────────────────────────────┤
│  + addVehicle(Vehicle): void                                                 │
│  + removeVehicle(Vehicle): void                                              │
│  + findAvailable(VehicleType): Vehicle     «synchronized»                    │
│  + countAvailable(VehicleType): long                                         │
│  + getAllVehicles(): List<Vehicle>                                            │
└──────────────────────────────────────────────────────────────────────────────┘


┌──────────────────────────────────────────────────────────────────────────────┐
│                             Reservation                                      │
├──────────────────────────────────────────────────────────────────────────────┤
│  - id: String                                                                │
│  - customer: Customer                                                        │
│  - vehicleType: VehicleType                                                  │
│  - pickupLocation: Location                                                  │
│  - returnLocation: Location                                                  │
│  - startDate: LocalDate                                                      │
│  - endDate: LocalDate                                                        │
│  - equipment: List<Equipment>                                                │
│  - status: ReservationStatus                                                 │
│  - assignedVehicle: Vehicle                                                  │
│  - actualReturnDate: LocalDate                                               │
│  - totalCost: double                                                         │
├──────────────────────────────────────────────────────────────────────────────┤
│  + getPlannedDays(): long                                                    │
│  + getters for all fields                                                    │
│  + setStatus(ReservationStatus)                                              │
│  + setAssignedVehicle(Vehicle)                                               │
│  + setActualReturnDate(LocalDate)                                            │
│  + setTotalCost(double)                                                      │
└──────────────────────────────────────────────────────────────────────────────┘


         ┌─────────────────────────────────┐
         │     «interface»                 │
         │     PricingStrategy             │
         ├─────────────────────────────────┤
         │  + calculate(Reservation):double│
         └──────────┬──────────────────────┘
                    │ implements
          ┌─────────┴──────────┐
          ▼                    ▼
┌──────────────────────┐  ┌────────────────────────────┐
│ StandardPricing      │  │  WeekendPricing            │
│ Strategy             │  │  Strategy                  │
├──────────────────────┤  ├────────────────────────────┤
│ LATE_FEE_MULT = 1.5  │  │  WEEKEND_SURCHARGE = 1.25  │
├──────────────────────┤  │  LATE_FEE_MULT = 1.5       │
│ + calculate(): double│  ├────────────────────────────┤
│ - computeLateFee()   │  │  + calculate(): double     │
└──────────────────────┘  └────────────────────────────┘


         ┌─────────────────────────────────────────┐
         │        «interface»                       │
         │        RentalObserver                    │
         ├─────────────────────────────────────────┤
         │  + onReservationCreated(Reservation)     │
         │  + onVehiclePickedUp(Reservation)        │
         │  + onVehicleReturned(Reservation)        │
         └──────────────────┬──────────────────────┘
                            │ implements
                            ▼
         ┌─────────────────────────────────────────┐
         │        LoggingObserver                   │
         ├─────────────────────────────────────────┤
         │  + onReservationCreated(Reservation)     │
         │  + onVehiclePickedUp(Reservation)        │
         │  + onVehicleReturned(Reservation)        │
         └─────────────────────────────────────────┘


┌──────────────────────────────────────────────────────────────────────────────┐
│                           RentalService            «synchronized»            │
├──────────────────────────────────────────────────────────────────────────────┤
│  - reservations: Map<String, Reservation>    «ConcurrentHashMap»             │
│  - observers: List<RentalObserver>                                           │
│  - pricingStrategy: PricingStrategy                                          │
│  - counter: AtomicInteger                                                    │
├──────────────────────────────────────────────────────────────────────────────┤
│  + addObserver(RentalObserver): void                                         │
│  + setPricingStrategy(PricingStrategy): void                                 │
│  + makeReservation(Customer, VehicleType, Location, Location,                │
│                    LocalDate, LocalDate, List<Equipment>): Reservation       │
│  + pickupVehicle(String reservationId): void                                 │
│  + returnVehicle(String reservationId, LocalDate actualReturn): void         │
│  + getReservation(String id): Reservation                                    │
│  - notifyAll(Consumer<RentalObserver>): void                                 │
└──────────────────────────────────────────────────────────────────────────────┘
```

---

## 2. Relationship Diagram (how classes connect)

```
                          ┌──────────────┐
                          │ RentalService│
                          └──────┬───────┘
                                 │
              ┌──────────────────┼───────────────────┐
              │ has-a            │ has-a              │ has-many
              ▼                  ▼                    ▼
    ┌─────────────────┐  ┌──────────────┐   ┌──────────────┐
    │ PricingStrategy  │  │ Reservation  │   │RentalObserver│
    │   «interface»    │  │  (Map)       │   │ «interface»  │
    └────────┬────────┘  └──────┬───────┘   └──────┬───────┘
             │                  │                   │
     implements             has-a (many)        implements
       ┌─────┴─────┐           │                   │
       ▼           ▼           │                   ▼
 ┌──────────┐ ┌──────────┐    │          ┌─────────────────┐
 │ Standard │ │ Weekend  │    │          │ LoggingObserver  │
 │ Pricing  │ │ Pricing  │    │          └─────────────────┘
 └──────────┘ └──────────┘    │
                               │
         ┌──────────┬──────────┼──────────┬──────────┐
         │          │          │          │          │
         ▼          ▼          ▼          ▼          ▼
    ┌─────────┐ ┌────────┐ ┌────────┐ ┌────────┐ ┌───────────┐
    │Customer │ │Vehicle │ │Location│ │Location│ │Equipment  │
    │         │ │        │ │(pickup)│ │(return)│ │  List     │
    └─────────┘ └───┬────┘ └───┬────┘ └────────┘ └───────────┘
                    │          │
                    │ has-a    │ has-many
                    ▼          ▼
              ┌──────────┐  ┌──────────┐
              │VehicleType│  │ Vehicle  │
              │  «enum»  │  │ (Map)    │
              └──────────┘  └──────────┘
```

---

## 3. Vehicle State Diagram

```
                    ┌───────────────┐
                    │   [created]   │
                    └───────┬───────┘
                            │
                            ▼
                ┌───────────────────────┐
           ┌───→│      AVAILABLE        │←──────────────────────┐
           │    └───────────┬───────────┘                       │
           │                │                                   │
           │                │ makeReservation()                 │
           │                │ [vehicle found at location]       │
           │                ▼                                   │
           │    ┌───────────────────────┐                       │
           │    │      RESERVED         │                       │
           │    └───────────┬───────────┘                       │
           │                │                                   │
           │                │ pickupVehicle()                   │ returnVehicle()
           │                │ [reservation is ACTIVE]           │ [calculate cost,
           │                ▼                                   │  move to return
           │    ┌───────────────────────┐                       │  location]
           │    │       RENTED          │───────────────────────┘
           │    └───────────────────────┘
           │
           │    ┌───────────────────────┐
           └────│  UNDER_MAINTENANCE    │
                └───────────────────────┘
                  (manual status change)
```

---

## 4. Reservation State Diagram

```
                    ┌───────────────┐
                    │   [created]   │
                    └───────┬───────┘
                            │
                            │ makeReservation()
                            ▼
                ┌───────────────────────┐
                │       ACTIVE          │──────────────┐
                └───────────┬───────────┘              │
                            │                          │ (future)
                            │ pickupVehicle()          │ cancelReservation()
                            ▼                          ▼
                ┌───────────────────────┐  ┌───────────────────────┐
                │     PICKED_UP         │  │     CANCELLED         │
                └───────────┬───────────┘  └───────────────────────┘
                            │
                            │ returnVehicle()
                            │ [cost calculated]
                            ▼
                ┌───────────────────────┐
                │     COMPLETED         │
                └───────────────────────┘
```

---

## 5. Sequence Diagram — makeReservation

```
 Customer       CarRentalSystemDemo     RentalService        Location         Vehicle
    │                  │                     │                   │                │
    │  rent SUV        │                     │                   │                │
    │─────────────────→│                     │                   │                │
    │                  │  makeReservation()   │                   │                │
    │                  │────────────────────→│                   │                │
    │                  │                     │  findAvailable(SUV)│                │
    │                  │                     │──────────────────→│                │
    │                  │                     │                   │  filter by     │
    │                  │                     │                   │  type+AVAILABLE │
    │                  │                     │  Vehicle V1       │                │
    │                  │                     │←──────────────────│                │
    │                  │                     │                   │                │
    │                  │                     │  setStatus(RESERVED)               │
    │                  │                     │───────────────────────────────────→│
    │                  │                     │                                    │
    │                  │                     │  create Reservation                │
    │                  │                     │  assign V1 to reservation          │
    │                  │                     │                                    │
    │                  │                     │  notify observers                  │
    │                  │                     │──→ [NOTIFY] RES-1 created          │
    │                  │                     │                                    │
    │                  │  Reservation RES-1  │                                    │
    │                  │←────────────────────│                                    │
    │  RES-1           │                     │                                    │
    │←─────────────────│                     │                                    │
```

---

## 6. Sequence Diagram — pickupVehicle

```
 Customer       CarRentalSystemDemo     RentalService       Reservation       Vehicle
    │                  │                     │                   │                │
    │  pickup RES-1    │                     │                   │                │
    │─────────────────→│                     │                   │                │
    │                  │  pickupVehicle(      │                   │                │
    │                  │    "RES-1")          │                   │                │
    │                  │────────────────────→│                   │                │
    │                  │                     │  getReservation()  │                │
    │                  │                     │──────────────────→│                │
    │                  │                     │  r (status=ACTIVE) │                │
    │                  │                     │←──────────────────│                │
    │                  │                     │                   │                │
    │                  │                     │  validate status == ACTIVE         │
    │                  │                     │                   │                │
    │                  │                     │  vehicle.setStatus(RENTED)         │
    │                  │                     │───────────────────────────────────→│
    │                  │                     │                   │                │
    │                  │                     │  r.setStatus(PICKED_UP)            │
    │                  │                     │──────────────────→│                │
    │                  │                     │                   │                │
    │                  │                     │  notify observers                  │
    │                  │                     │──→ [NOTIFY] Vehicle picked up      │
    │                  │                     │                                    │
    │                  │       void          │                                    │
    │                  │←────────────────────│                                    │
```

---

## 7. Sequence Diagram — returnVehicle (with late fee)

```
 Customer    CarRentalSystemDemo  RentalService    PricingStrategy   Reservation   Vehicle    Location(s)
    │               │                  │                 │               │            │            │
    │  return       │                  │                 │               │            │            │
    │  RES-1        │                  │                 │               │            │            │
    │──────────────→│                  │                 │               │            │            │
    │               │  returnVehicle(  │                 │               │            │            │
    │               │   "RES-1", date) │                 │               │            │            │
    │               │─────────────────→│                 │               │            │            │
    │               │                  │  getReservation │               │            │            │
    │               │                  │────────────────────────────────→│            │            │
    │               │                  │  r (PICKED_UP)  │               │            │            │
    │               │                  │←────────────────────────────────│            │            │
    │               │                  │                 │               │            │            │
    │               │                  │  r.setActualReturnDate(date)    │            │            │
    │               │                  │────────────────────────────────→│            │            │
    │               │                  │                 │               │            │            │
    │               │                  │  calculate(r)   │               │            │            │
    │               │                  │────────────────→│               │            │            │
    │               │                  │                 │  getDailyRate │            │            │
    │               │                  │                 │  getEquipment │            │            │
    │               │                  │                 │  compute late │            │            │
    │               │                  │  totalCost      │               │            │            │
    │               │                  │←────────────────│               │            │            │
    │               │                  │                 │               │            │            │
    │               │                  │  r.setTotalCost(cost)           │            │            │
    │               │                  │────────────────────────────────→│            │            │
    │               │                  │  r.setStatus(COMPLETED)        │            │            │
    │               │                  │────────────────────────────────→│            │            │
    │               │                  │                 │               │            │            │
    │               │                  │  vehicle.setStatus(AVAILABLE)   │            │            │
    │               │                  │───────────────────────────────────────────→ │            │
    │               │                  │                 │               │            │            │
    │               │                  │  pickupLoc.removeVehicle(v)     │            │            │
    │               │                  │──────────────────────────────────────────────────────────→│
    │               │                  │  returnLoc.addVehicle(v)        │            │            │
    │               │                  │──────────────────────────────────────────────────────────→│
    │               │                  │                 │               │            │            │
    │               │                  │  notify observers               │            │            │
    │               │                  │──→ [NOTIFY] Returned, $744.00   │            │            │
    │               │                  │                 │               │            │            │
    │               │       void       │                 │               │            │            │
    │               │←─────────────────│                 │               │            │            │
```

---

## 8. Strategy Pattern — Class Diagram (zoomed in)

```
                        ┌──────────────────────┐
                        │    RentalService      │
                        ├──────────────────────┤
                        │                      │
                        │  - pricingStrategy ──────┐
                        │                      │   │
                        └──────────────────────┘   │
                                                   │ uses
                                                   ▼
                              ┌──────────────────────────────┐
                              │    «interface»               │
                              │    PricingStrategy           │
                              ├──────────────────────────────┤
                              │ + calculate(Reservation)     │
                              │            : double          │
                              └──────────────┬───────────────┘
                                             │
                                   implements│
                              ┌──────────────┴───────────────┐
                              │                              │
                              ▼                              ▼
               ┌───────────────────────┐    ┌───────────────────────────┐
               │ StandardPricing       │    │ WeekendPricing            │
               │ Strategy              │    │ Strategy                  │
               ├───────────────────────┤    ├───────────────────────────┤
               │ LATE_FEE_MULT = 1.5   │    │ WEEKEND_SURCHARGE = 1.25  │
               ├───────────────────────┤    │ LATE_FEE_MULT = 1.5       │
               │ + calculate()         │    ├───────────────────────────┤
               │ - computeLateFee()    │    │ + calculate()             │
               └───────────────────────┘    └───────────────────────────┘

  Swap at runtime:  service.setPricingStrategy(new WeekendPricingStrategy());
```

---

## 9. Observer Pattern — Class Diagram (zoomed in)

```
                        ┌──────────────────────┐
                        │    RentalService      │
                        ├──────────────────────┤
                        │                      │
                        │  - observers: List ──────┐
                        │                      │   │
                        │  + addObserver()      │   │
                        └──────────────────────┘   │
                                                   │ notifies (1..*)
                                                   ▼
                              ┌──────────────────────────────────────┐
                              │    «interface»                       │
                              │    RentalObserver                    │
                              ├──────────────────────────────────────┤
                              │ + onReservationCreated(Reservation)  │
                              │ + onVehiclePickedUp(Reservation)     │
                              │ + onVehicleReturned(Reservation)     │
                              └──────────────────┬───────────────────┘
                                                 │
                                       implements│
                              ┌──────────────────┴───────────────────┐
                              │                                      │
                              ▼                                      ▼
               ┌───────────────────────────┐          ┌───────────────────────┐
               │    LoggingObserver        │          │    (future)           │
               ├───────────────────────────┤          │    EmailObserver      │
               │ + onReservationCreated()  │          ├───────────────────────┤
               │ + onVehiclePickedUp()     │          │ + onReservationCreated│
               │ + onVehicleReturned()     │          │ + onVehiclePickedUp   │
               └───────────────────────────┘          │ + onVehicleReturned   │
                                                      └───────────────────────┘

  Extend:  service.addObserver(new EmailObserver());
```
