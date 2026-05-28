import java.util.List;

/** Assign the closest available driver to the pickup point. */
public class NearestDriverMatchingStrategy implements MatchingStrategy {

    @Override
    public Driver findDriver(Location pickup, List<Driver> availableDrivers) {
        Driver nearest = null;
        double bestDistance = Double.MAX_VALUE;
        for (Driver driver : availableDrivers) {
            double distance = driver.getLocation().distanceTo(pickup);
            if (distance < bestDistance) {
                bestDistance = distance;
                nearest = driver;
            }
        }
        return nearest;
    }
}
