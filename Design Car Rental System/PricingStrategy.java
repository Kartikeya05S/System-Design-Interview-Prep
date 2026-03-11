/**
 * Strategy Pattern — swap pricing logic without touching the service.
 * Each implementation defines its own formula for rental cost.
 */
interface PricingStrategy {
    double calculate(Reservation reservation);
}
