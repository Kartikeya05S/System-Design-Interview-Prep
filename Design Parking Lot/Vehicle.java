import java.util.UUID;

class Vehicle {
    private final String vehicleId;
    private final String licensePlate;
    private final VehicleType type;

    public Vehicle(String licensePlate, VehicleType type) {
        this.vehicleId = UUID.randomUUID().toString();
        this.licensePlate = licensePlate;
        this.type = type;
    }

    public String getVehicleId() { return vehicleId; }
    public String getLicensePlate() { return licensePlate; }
    public VehicleType getType() { return type; }
}
