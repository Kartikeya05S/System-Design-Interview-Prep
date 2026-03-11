import java.time.temporal.ChronoUnit;

/** Flat daily rate. Late returns incur 1.5x per extra day. */
class StandardPricingStrategy implements PricingStrategy {

    private static final double LATE_FEE_MULTIPLIER = 1.5;

    @Override
    public double calculate(Reservation reservation) {
        long days = reservation.getPlannedDays();
        double vehicleCost = reservation.getVehicleType().getDailyRate() * days;

        double equipmentCost = reservation.getEquipment().stream()
                .mapToDouble(e -> e.getDailyRate() * days)
                .sum();

        double lateFee = computeLateFee(reservation);
        return vehicleCost + equipmentCost + lateFee;
    }

    private double computeLateFee(Reservation reservation) {
        if (reservation.getActualReturnDate() == null
                || !reservation.getActualReturnDate().isAfter(reservation.getEndDate())) {
            return 0;
        }
        long lateDays = ChronoUnit.DAYS.between(reservation.getEndDate(), reservation.getActualReturnDate());
        return reservation.getVehicleType().getDailyRate() * lateDays * LATE_FEE_MULTIPLIER;
    }
}
