/** Add-on equipment with per-day pricing. */
enum Equipment {
    GPS("GPS Navigation", 10.0),
    CHILD_SEAT("Child Seat", 8.0),
    INSURANCE("Insurance", 25.0);

    private final String displayName;
    private final double dailyRate;

    Equipment(String displayName, double dailyRate) {
        this.displayName = displayName;
        this.dailyRate = dailyRate;
    }

    String getDisplayName() { return displayName; }
    double getDailyRate() { return dailyRate; }
}
