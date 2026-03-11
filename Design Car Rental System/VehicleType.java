enum VehicleType {
    ECONOMY("Economy", 30.0),
    COMPACT("Compact", 45.0),
    SUV("SUV", 70.0),
    LUXURY("Luxury", 120.0),
    VAN("Van", 80.0);

    private final String displayName;
    private final double dailyRate;

    VehicleType(String displayName, double dailyRate) {
        this.displayName = displayName;
        this.dailyRate = dailyRate;
    }

    String getDisplayName() { return displayName; }
    double getDailyRate() { return dailyRate; }
}
