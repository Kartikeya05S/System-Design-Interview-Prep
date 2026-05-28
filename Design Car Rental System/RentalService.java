import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Main orchestrator — handles reservations, pickups, and returns.
 * Thread-safe: synchronized on mutation methods to prevent double-booking.
 * Uses Strategy for pricing and Observer for event notifications.
 */
class RentalService {

    private final Map<String, Reservation> reservations;
    private final List<RentalObserver> observers;
    private PricingStrategy pricingStrategy;
    private final AtomicInteger counter;

    RentalService(PricingStrategy pricingStrategy) {
        this.reservations = new ConcurrentHashMap<>();
        this.observers = new ArrayList<>();
        this.pricingStrategy = pricingStrategy;
        this.counter = new AtomicInteger(0);
    }

    void addObserver(RentalObserver observer) { observers.add(observer); }

    /** Swap pricing strategy at runtime (e.g., switch to weekend pricing). */
    void setPricingStrategy(PricingStrategy strategy) { this.pricingStrategy = strategy; }

    // ── Core Operations ──────────────────────────────────────────────────────

    /**
     * Reserve a vehicle. Finds an available vehicle of the requested type
     * at the pickup location and marks it RESERVED to prevent double-booking.
     */
    synchronized Reservation makeReservation(Customer customer, VehicleType type,
            Location pickup, Location returnLoc,
            LocalDate start, LocalDate end,
            List<Equipment> equipment) {

        Vehicle available = pickup.findAvailable(type);
        if (available == null) {
            throw new IllegalStateException(
                    "No " + type.getDisplayName() + " available at " + pickup.getName());
        }

        available.setStatus(VehicleStatus.RESERVED);

        String id = "RES-" + counter.incrementAndGet();
        Reservation reservation = new Reservation(
                id, customer, type, pickup, returnLoc, start, end, equipment);
        reservation.setAssignedVehicle(available);
        reservations.put(id, reservation);

        notifyObservers(o -> o.onReservationCreated(reservation));
        return reservation;
    }

    /** Customer picks up the reserved vehicle. */
    synchronized void pickupVehicle(String reservationId) {
        Reservation r = getReservation(reservationId);
        if (r.getStatus() != ReservationStatus.ACTIVE) {
            throw new IllegalStateException("Reservation " + reservationId + " is not active");
        }

        r.getAssignedVehicle().setStatus(VehicleStatus.RENTED);
        r.setStatus(ReservationStatus.PICKED_UP);

        notifyObservers(o -> o.onVehiclePickedUp(r));
    }

    /**
     * Customer returns the vehicle.
     * Calculates cost (including late fees), moves vehicle to return location.
     */
    synchronized void returnVehicle(String reservationId, LocalDate actualReturnDate) {
        Reservation r = getReservation(reservationId);
        if (r.getStatus() != ReservationStatus.PICKED_UP) {
            throw new IllegalStateException("Vehicle for " + reservationId + " was not picked up");
        }

        r.setActualReturnDate(actualReturnDate);
        r.setTotalCost(pricingStrategy.calculate(r));
        r.setStatus(ReservationStatus.COMPLETED);

        // Move vehicle to return location (handles one-way rentals)
        Vehicle vehicle = r.getAssignedVehicle();
        vehicle.setStatus(VehicleStatus.AVAILABLE);
        r.getPickupLocation().removeVehicle(vehicle);
        r.getReturnLocation().addVehicle(vehicle);
        vehicle.setCurrentLocation(r.getReturnLocation());

        notifyObservers(o -> o.onVehicleReturned(r));
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    Reservation getReservation(String id) {
        Reservation r = reservations.get(id);
        if (r == null) throw new IllegalArgumentException("Reservation not found: " + id);
        return r;
    }

    private void notifyObservers(java.util.function.Consumer<RentalObserver> event) {
        observers.forEach(event);
    }
}
