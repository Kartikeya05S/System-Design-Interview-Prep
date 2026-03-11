class Vehicle {

    private final String id;
    private final String licensePlate;
    private final VehicleType type;
    private VehicleStatus status;
    private Location currentLocation;

    Vehicle(String id, String licensePlate, VehicleType type, Location location) {
        this.id = id;
        this.licensePlate = licensePlate;
        this.type = type;
        this.status = VehicleStatus.AVAILABLE;
        this.currentLocation = location;
    }

    String getId() { return id; }
    String getLicensePlate() { return licensePlate; }
    VehicleType getType() { return type; }
    VehicleStatus getStatus() { return status; }
    Location getCurrentLocation() { return currentLocation; }

    void setStatus(VehicleStatus status) { this.status = status; }
    void setCurrentLocation(Location location) { this.currentLocation = location; }

    @Override
    public String toString() {
        return type.getDisplayName() + " [" + licensePlate + "] — " + status;
    }
}
