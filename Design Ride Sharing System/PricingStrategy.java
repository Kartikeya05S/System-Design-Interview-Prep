/** Strategy pattern: how a fare is computed (normal, surge, flat, ...). */
public interface PricingStrategy {
    double calculateFare(double distance);
}
