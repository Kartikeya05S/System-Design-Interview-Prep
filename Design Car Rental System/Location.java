import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** A rental location that holds an inventory of vehicles. Thread-safe. */
class Location {

    private final String id;
    private final String name;
    private final String address;
    private final Map<String, Vehicle> vehicles;

    Location(String id, String name, String address) {
        this.id = id;
        this.name = name;
        this.address = address;
        this.vehicles = new ConcurrentHashMap<>();
    }

    String getId() { return id; }
    String getName() { return name; }
    String getAddress() { return address; }

    void addVehicle(Vehicle vehicle) {
        vehicles.put(vehicle.getId(), vehicle);
    }

    void removeVehicle(Vehicle vehicle) {
        vehicles.remove(vehicle.getId());
    }

    /** Find first available vehicle of given type at this location. */
    synchronized Vehicle findAvailable(VehicleType type) {
        return vehicles.values().stream()
                .filter(v -> v.getType() == type && v.getStatus() == VehicleStatus.AVAILABLE)
                .findFirst()
                .orElse(null);
    }

    /** Count available vehicles of a given type. */
    long countAvailable(VehicleType type) {
        return vehicles.values().stream()
                .filter(v -> v.getType() == type && v.getStatus() == VehicleStatus.AVAILABLE)
                .count();
    }

    List<Vehicle> getAllVehicles() {
        return new ArrayList<>(vehicles.values());
    }
}
