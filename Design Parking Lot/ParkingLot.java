import java.util.ArrayList;
import java.util.List;
import java.util.Map;

class ParkingLot {
    private final List<ParkingFloor> floors;

    public ParkingLot() {
        this.floors = new ArrayList<>();
    }

    public void addFloor(ParkingFloor floor) {
        if (floor != null) {
            floors.add(floor);
        }
    }

    public List<ParkingFloor> getFloors() {
        return new ArrayList<>(floors);
    }

    public synchronized ParkingTicket parkVehicle(Vehicle vehicle) {
        SpotSize requiredSize = getRequiredSize(vehicle.getType());
        for (ParkingFloor floor : floors) {
            ParkingSpot spot = floor.findAvailableSpot(requiredSize);
            if (spot != null) {
                spot.park(vehicle);
                floor.markOccupied(spot);
                return new ParkingTicket(vehicle, spot, floor.getFloorNumber(), java.time.LocalDateTime.now());
            }
        }
        return null;
    }

    public synchronized void releaseSpot(ParkingTicket ticket) {
        if (ticket == null) {
            return;
        }
        for (ParkingFloor floor : floors) {
            if (floor.getFloorNumber() == ticket.getFloorNumber()) {
                ParkingSpot spot = ticket.getSpot();
                spot.release();
                floor.markAvailable(spot);
                return;
            }
        }
    }

    public Map<Integer, Map<SpotSize, Integer>> getAvailabilityByFloor() {
        Map<Integer, Map<SpotSize, Integer>> availability = new java.util.HashMap<>();
        for (ParkingFloor floor : floors) {
            availability.put(floor.getFloorNumber(), floor.getAvailability());
        }
        return availability;
    }

    private SpotSize getRequiredSize(VehicleType type) {
        switch (type) {
            case BIKE:
                return SpotSize.SMALL;
            case CAR:
                return SpotSize.MEDIUM;
            case TRUCK:
                return SpotSize.LARGE;
            default:
                return SpotSize.MEDIUM;
        }
    }
}
