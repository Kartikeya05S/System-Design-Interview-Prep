class ParkingSpot {
    private final String spotId;
    private final SpotSize size;
    private Vehicle currentVehicle;

    public ParkingSpot(String spotId, SpotSize size) {
        this.spotId = spotId;
        this.size = size;
    }

    public String getSpotId() { return spotId; }
    public SpotSize getSize() { return size; }
    public boolean isAvailable() { return currentVehicle == null; }
    public Vehicle getCurrentVehicle() { return currentVehicle; }

    public void park(Vehicle vehicle) {
        this.currentVehicle = vehicle;
    }

    public void release() {
        this.currentVehicle = null;
    }
}
