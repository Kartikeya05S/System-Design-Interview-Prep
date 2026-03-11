import java.time.Duration;

class FlatRatePricing implements PricingStrategy {
    private final double hourlyRate;

    public FlatRatePricing(double hourlyRate) {
        this.hourlyRate = hourlyRate;
    }

    @Override
    public double calculateFee(Vehicle vehicle, Duration duration) {
        long minutes = Math.max(1, duration.toMinutes());
        double hours = Math.ceil(minutes / 60.0);
        return hours * hourlyRate;
    }
}
