public class Trip {
    private final String id;
    private final Rider rider;
    private final Location source;
    private final Location destination;
    private Driver driver;
    private TripStatus status;
    private double fare;

    public Trip(String id, Rider rider, Location source, Location destination) {
        this.id = id;
        this.rider = rider;
        this.source = source;
        this.destination = destination;
        this.status = TripStatus.REQUESTED;
    }

    public String getId() {
        return id;
    }

    public Rider getRider() {
        return rider;
    }

    public Location getSource() {
        return source;
    }

    public Location getDestination() {
        return destination;
    }

    public Driver getDriver() {
        return driver;
    }

    public void setDriver(Driver driver) {
        this.driver = driver;
    }

    public TripStatus getStatus() {
        return status;
    }

    public void setStatus(TripStatus status) {
        this.status = status;
    }

    public double getFare() {
        return fare;
    }

    public void setFare(double fare) {
        this.fare = fare;
    }
}
