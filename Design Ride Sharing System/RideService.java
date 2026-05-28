import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Orchestrates ride requests, matching, and the trip lifecycle.
 *
 * `requestRide` is synchronized: finding a free driver and marking them ON_TRIP
 * must be one atomic step, or two riders could be assigned the same driver.
 */
public class RideService {
    private final Map<String, Driver> drivers = new HashMap<>();
    private final Map<String, Trip> trips = new HashMap<>();
    private final MatchingStrategy matchingStrategy;
    private final PricingStrategy pricingStrategy;
    private int tripCounter = 0;

    public RideService(MatchingStrategy matchingStrategy, PricingStrategy pricingStrategy) {
        this.matchingStrategy = matchingStrategy;
        this.pricingStrategy = pricingStrategy;
    }

    public void registerDriver(Driver driver) {
        drivers.put(driver.getId(), driver);
    }

    /** Match the request to a driver and create a trip, or cancel it if none are free. */
    public synchronized Trip requestRide(Rider rider, Location source, Location destination) {
        Trip trip = new Trip("TRIP" + (++tripCounter), rider, source, destination);
        trips.put(trip.getId(), trip);

        Driver driver = matchingStrategy.findDriver(source, availableDrivers());
        if (driver == null) {
            trip.setStatus(TripStatus.CANCELLED);
            System.out.println("[RIDE] " + rider.getName() + ": no driver available, trip cancelled.");
            return trip;
        }

        driver.setStatus(DriverStatus.ON_TRIP);
        trip.setDriver(driver);
        trip.setStatus(TripStatus.ASSIGNED);
        System.out.printf("[RIDE] %s matched with driver %s (%.2f units away).%n",
                rider.getName(), driver.getName(), driver.getLocation().distanceTo(source));
        return trip;
    }

    public void startTrip(Trip trip) {
        if (trip.getStatus() != TripStatus.ASSIGNED) {
            throw new IllegalStateException("Trip must be ASSIGNED to start");
        }
        trip.setStatus(TripStatus.IN_PROGRESS);
        System.out.println("[RIDE] Trip " + trip.getId() + " started.");
    }

    /** End the trip: price it, move the driver to the drop-off, and free them. */
    public void endTrip(Trip trip) {
        if (trip.getStatus() != TripStatus.IN_PROGRESS) {
            throw new IllegalStateException("Trip must be IN_PROGRESS to end");
        }
        double distance = trip.getSource().distanceTo(trip.getDestination());
        trip.setFare(pricingStrategy.calculateFare(distance));
        trip.setStatus(TripStatus.COMPLETED);

        Driver driver = trip.getDriver();
        driver.setLocation(trip.getDestination());
        driver.setStatus(DriverStatus.AVAILABLE);

        System.out.printf("[RIDE] Trip %s completed. Fare: $%.2f%n", trip.getId(), trip.getFare());
    }

    private List<Driver> availableDrivers() {
        List<Driver> free = new ArrayList<>();
        for (Driver d : drivers.values()) {
            if (d.isAvailable()) {
                free.add(d);
            }
        }
        return free;
    }
}
