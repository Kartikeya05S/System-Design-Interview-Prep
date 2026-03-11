import java.time.LocalDate;
import java.util.List;

class CarRentalSystemDemo {

    public static void main(String[] args) {

        // ── Setup locations & vehicles ───────────────────────────────────────
        Location airport = new Location("L1", "Airport Hub", "123 Airport Rd");
        Location downtown = new Location("L2", "Downtown Office", "456 Main St");

        Vehicle v1 = new Vehicle("V1", "KA-01-1234", VehicleType.SUV, airport);
        Vehicle v2 = new Vehicle("V2", "KA-01-5678", VehicleType.ECONOMY, airport);
        Vehicle v3 = new Vehicle("V3", "KA-02-9999", VehicleType.LUXURY, downtown);
        airport.addVehicle(v1);
        airport.addVehicle(v2);
        downtown.addVehicle(v3);

        Customer alice = new Customer("C1", "Alice", "alice@email.com", "DL-001");
        Customer bob   = new Customer("C2", "Bob",   "bob@email.com",   "DL-002");

        // ── Create service with standard pricing + logging observer ─────────
        RentalService service = new RentalService(new StandardPricingStrategy());
        service.addObserver(new LoggingObserver());

        // ─────────────────────────────────────────────────────────────────────
        header("1. Normal Reservation — Same Location Return");
        // ─────────────────────────────────────────────────────────────────────
        Reservation r1 = service.makeReservation(
                alice, VehicleType.SUV, airport, airport,
                LocalDate.of(2026, 3, 10), LocalDate.of(2026, 3, 15),
                List.of(Equipment.GPS, Equipment.INSURANCE));

        System.out.println("  Reservation: " + r1.getId()
                + " | Vehicle: " + r1.getAssignedVehicle().getLicensePlate()
                + " | Days: " + r1.getPlannedDays());

        service.pickupVehicle(r1.getId());
        service.returnVehicle(r1.getId(), LocalDate.of(2026, 3, 15));
        // Cost: 5 days * ($70 SUV + $10 GPS + $25 Insurance) = 5 * 105 = $525

        // ─────────────────────────────────────────────────────────────────────
        header("2. One-Way Rental — Airport to Downtown");
        // ─────────────────────────────────────────────────────────────────────
        Reservation r2 = service.makeReservation(
                bob, VehicleType.ECONOMY, airport, downtown,
                LocalDate.of(2026, 3, 12), LocalDate.of(2026, 3, 14),
                List.of());

        service.pickupVehicle(r2.getId());
        service.returnVehicle(r2.getId(), LocalDate.of(2026, 3, 14));
        // Cost: 2 days * $30 = $60.  Vehicle now at Downtown.

        System.out.println("  Vehicle " + r2.getAssignedVehicle().getLicensePlate()
                + " now at: " + r2.getAssignedVehicle().getCurrentLocation().getName());

        // ─────────────────────────────────────────────────────────────────────
        header("3. Late Return (1 extra day at 1.5x)");
        // ─────────────────────────────────────────────────────────────────────
        Reservation r3 = service.makeReservation(
                alice, VehicleType.LUXURY, downtown, downtown,
                LocalDate.of(2026, 3, 20), LocalDate.of(2026, 3, 23),
                List.of(Equipment.CHILD_SEAT));

        service.pickupVehicle(r3.getId());
        service.returnVehicle(r3.getId(), LocalDate.of(2026, 3, 25));  // 2 days late!
        // Base: 3 * ($120 + $8) = $384, Late: 2 * $120 * 1.5 = $360, Total = $744

        // ─────────────────────────────────────────────────────────────────────
        header("4. Weekend Pricing Strategy");
        // ─────────────────────────────────────────────────────────────────────
        service.setPricingStrategy(new WeekendPricingStrategy());

        // Re-add a vehicle at airport (v1 was returned there in test 1)
        Reservation r4 = service.makeReservation(
                bob, VehicleType.SUV, airport, airport,
                LocalDate.of(2026, 3, 13), LocalDate.of(2026, 3, 16), // Fri-Mon (2 weekdays, 1 weekend day)
                List.of());

        service.pickupVehicle(r4.getId());
        service.returnVehicle(r4.getId(), LocalDate.of(2026, 3, 16));
        // Fri=$70, Sat=$87.5, Sun=$87.5 = $245 ... wait let me recalc
        // Mar 13 = Fri (weekday), Mar 14 = Sat (weekend), Mar 15 = Sun (weekend)
        // 1 weekday * $70 + 2 weekend * $70 * 1.25 = $70 + $175 = $245

        // ─────────────────────────────────────────────────────────────────────
        header("5. Error Handling — No Vehicles Available");
        // ─────────────────────────────────────────────────────────────────────
        try {
            // No VANs exist anywhere in our system
            service.makeReservation(
                    alice, VehicleType.VAN, airport, airport,
                    LocalDate.of(2026, 4, 1), LocalDate.of(2026, 4, 5),
                    List.of());
        } catch (IllegalStateException e) {
            System.out.println("  Expected error: " + e.getMessage());
        }

        // ─────────────────────────────────────────────────────────────────────
        header("6. Error Handling — Double Pickup");
        // ─────────────────────────────────────────────────────────────────────
        try {
            service.pickupVehicle(r1.getId());  // already completed
        } catch (IllegalStateException e) {
            System.out.println("  Expected error: " + e.getMessage());
        }

        System.out.println("\n" + "=".repeat(55));
    }

    private static void header(String title) {
        System.out.println("\n--- " + title + " ---");
    }
}
