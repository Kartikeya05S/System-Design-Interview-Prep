import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

class ParkingFloor {
    private final int floorNumber;
    private final List<ParkingSpot> spots;
    private final Map<SpotSize, Integer> availableBySize;

    public ParkingFloor(int floorNumber) {
        this.floorNumber = floorNumber;
        this.spots = new ArrayList<>();
        this.availableBySize = new EnumMap<>(SpotSize.class);
        for (SpotSize size : SpotSize.values()) {
            availableBySize.put(size, 0);
        }
    }

    public int getFloorNumber() { return floorNumber; }
    public List<ParkingSpot> getSpots() { return new ArrayList<>(spots); }

    public void addSpot(ParkingSpot spot) {
        if (spot != null) {
            spots.add(spot);
            availableBySize.put(spot.getSize(), availableBySize.get(spot.getSize()) + 1);
        }
    }

    public Map<SpotSize, Integer> getAvailability() {
        return new EnumMap<>(availableBySize);
    }

    public ParkingSpot findAvailableSpot(SpotSize requiredSize) {
        for (ParkingSpot spot : spots) {
            if (spot.isAvailable() && spot.getSize() == requiredSize) {
                return spot;
            }
        }
        return null;
    }

    public void markOccupied(ParkingSpot spot) {
        availableBySize.put(spot.getSize(), availableBySize.get(spot.getSize()) - 1);
    }

    public void markAvailable(ParkingSpot spot) {
        availableBySize.put(spot.getSize(), availableBySize.get(spot.getSize()) + 1);
    }
}
