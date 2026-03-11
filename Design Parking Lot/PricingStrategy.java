import java.time.Duration;

interface PricingStrategy {
    double calculateFee(Vehicle vehicle, Duration duration);
}
