# Parking Lot Class Diagram & HLD

## Class Diagram

```mermaid
classDiagram
    class Vehicle {
        -String vehicleId
        -String licensePlate
        -VehicleType type
    }

    class ParkingSpot {
        -String spotId
        -SpotSize size
        -Vehicle currentVehicle
        +park(Vehicle)
        +release()
    }

    class ParkingFloor {
        -int floorNumber
        -List~ParkingSpot~ spots
        -Map~SpotSize, Integer~ availableBySize
        +addSpot(ParkingSpot)
        +findAvailableSpot(SpotSize)
        +getAvailability()
    }

    class ParkingLot {
        -List~ParkingFloor~ floors
        +parkVehicle(Vehicle)
        +releaseSpot(ParkingTicket)
        +getAvailabilityByFloor()
    }

    class ParkingTicket {
        -String ticketId
        -Vehicle vehicle
        -ParkingSpot spot
        -int floorNumber
        -LocalDateTime entryTime
        -LocalDateTime exitTime
        -double fee
    }

    class PricingStrategy {
        <<interface>>
        +calculateFee(Vehicle, Duration) double
    }

    class FlatRatePricing {
        -double hourlyRate
        +calculateFee(Vehicle, Duration) double
    }

    class VehicleTypePricing {
        -Map~VehicleType, Double~ hourlyRates
        +calculateFee(Vehicle, Duration) double
    }

    class ParkingService {
        -ParkingLot parkingLot
        -PricingStrategy pricingStrategy
        -Map~String, ParkingTicket~ activeTickets
        +enter(Vehicle) ParkingTicket
        +exit(String) ParkingTicket
        +getAvailability()
    }

    Vehicle --> VehicleType
    ParkingSpot --> SpotSize
    ParkingFloor "1" --> "*" ParkingSpot
    ParkingLot "1" --> "*" ParkingFloor
    ParkingTicket --> Vehicle
    ParkingTicket --> ParkingSpot
    ParkingService --> ParkingLot
    ParkingService --> PricingStrategy
    PricingStrategy <|.. FlatRatePricing
    PricingStrategy <|.. VehicleTypePricing
```

## High-Level Design (HLD)

```mermaid
flowchart LR
  U[Users/Operators] --> UI[UI/Entry Gate Terminal]
  UI --> GW[API Gateway]
  GW --> LOT[Parking Lot Service]
  GW --> PRICE[Pricing Service]
  GW --> AVAIL[Availability Service]

  LOT --> LOTDB[(Parking Lot DB)]
  PRICE --> PRICEDB[(Pricing Config DB)]
  AVAIL --> CACH[(Cache: Availability)]

  subgraph Scale
    GW --> LB[Load Balancer]
    LB --> LOT
    LB --> PRICE
    LB --> AVAIL
  end
```

### Notes
- `ParkingLot DB` stores floors, spots, and active tickets.
- `Cache` keeps fast availability counts per floor/size.
- Services scale horizontally behind a load balancer for large lots.
