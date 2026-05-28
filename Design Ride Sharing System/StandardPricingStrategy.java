/** Base fare plus a per-unit-distance rate. */
public class StandardPricingStrategy implements PricingStrategy {
    private final double baseFare;
    private final double ratePerUnit;

    public StandardPricingStrategy(double baseFare, double ratePerUnit) {
        this.baseFare = baseFare;
        this.ratePerUnit = ratePerUnit;
    }

    @Override
    public double calculateFare(double distance) {
        return Math.round((baseFare + ratePerUnit * distance) * 100.0) / 100.0;
    }
}
