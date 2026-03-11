import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** Weekdays at normal rate, weekends at 1.25x. Late returns at 1.5x. */
class WeekendPricingStrategy implements PricingStrategy {

    private static final double WEEKEND_SURCHARGE = 1.25;
    private static final double LATE_FEE_MULTIPLIER = 1.5;

    @Override
    public double calculate(Reservation reservation) {
        long weekdays = 0, weekends = 0;
        for (LocalDate d = reservation.getStartDate(); d.isBefore(reservation.getEndDate()); d = d.plusDays(1)) {
            DayOfWeek day = d.getDayOfWeek();
            if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) weekends++;
            else weekdays++;
        }

        double dailyRate = reservation.getVehicleType().getDailyRate();
        double vehicleCost = (weekdays * dailyRate) + (weekends * dailyRate * WEEKEND_SURCHARGE);

        long totalDays = weekdays + weekends;
        double equipmentCost = reservation.getEquipment().stream()
                .mapToDouble(e -> e.getDailyRate() * totalDays)
                .sum();

        double lateFee = 0;
        if (reservation.getActualReturnDate() != null
                && reservation.getActualReturnDate().isAfter(reservation.getEndDate())) {
            long lateDays = ChronoUnit.DAYS.between(reservation.getEndDate(), reservation.getActualReturnDate());
            lateFee = dailyRate * lateDays * LATE_FEE_MULTIPLIER;
        }

        return vehicleCost + equipmentCost + lateFee;
    }
}
