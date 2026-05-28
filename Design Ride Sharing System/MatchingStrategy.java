import java.util.List;

/**
 * Strategy pattern: pick which driver serves a request. Swap in surge-aware,
 * rating-based, or ETA-based matching without touching the service.
 */
public interface MatchingStrategy {
    Driver findDriver(Location pickup, List<Driver> availableDrivers);
}
