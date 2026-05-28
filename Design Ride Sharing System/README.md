# Ride Sharing System (Uber / Ola)

Match riders to nearby drivers and run a trip through its lifecycle.

## The interview points
- **Strategy pattern, twice**: `MatchingStrategy` (how to pick a driver) and `PricingStrategy` (how to price a trip). Both are swappable — surge pricing or ETA-based matching drop in without touching `RideService`.
- **Trip state machine**: `REQUESTED -> ASSIGNED -> IN_PROGRESS -> COMPLETED` (or `-> CANCELLED`). Each transition is guarded.
- **Concurrency — the hard part**: `requestRide` is `synchronized` so "find a free driver + mark them busy" is atomic. Without it, two simultaneous requests could grab the same driver.

## Model
| Class | Role |
|---|---|
| `Location` | 2D point + straight-line distance |
| `Rider`, `Driver` (+ `DriverStatus`) | the participants; driver is AVAILABLE / ON_TRIP / OFFLINE |
| `Trip` (+ `TripStatus`) | one ride and its lifecycle |
| `MatchingStrategy` / `NearestDriverMatchingStrategy` | choose the driver |
| `PricingStrategy` / `StandardPricingStrategy` | base fare + per-distance rate |
| `RideService` | registry + orchestration |

## Run
```bash
javac *.java && java RideSharingDemo
```

## Natural extensions (mention, don't over-build)
- Surge pricing strategy; driver ratings in matching.
- Spatial index (grid/quad-tree) instead of scanning all drivers.
- Per-driver locks instead of a service-wide lock for higher throughput.
