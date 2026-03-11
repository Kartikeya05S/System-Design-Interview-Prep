import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

class Reservation {

    private final String id;
    private final Customer customer;
    private final VehicleType vehicleType;
    private final Location pickupLocation;
    private final Location returnLocation;
    private final LocalDate startDate;
    private final LocalDate endDate;
    private final List<Equipment> equipment;
    private ReservationStatus status;
    private Vehicle assignedVehicle;
    private LocalDate actualReturnDate;
    private double totalCost;

    Reservation(String id, Customer customer, VehicleType vehicleType,
                Location pickupLocation, Location returnLocation,
                LocalDate startDate, LocalDate endDate, List<Equipment> equipment) {
        this.id = id;
        this.customer = customer;
        this.vehicleType = vehicleType;
        this.pickupLocation = pickupLocation;
        this.returnLocation = returnLocation;
        this.startDate = startDate;
        this.endDate = endDate;
        this.equipment = new ArrayList<>(equipment);
        this.status = ReservationStatus.ACTIVE;
    }

    long getPlannedDays() { return ChronoUnit.DAYS.between(startDate, endDate); }

    // ── Getters ──────────────────────────────────────────────────────────────

    String getId() { return id; }
    Customer getCustomer() { return customer; }
    VehicleType getVehicleType() { return vehicleType; }
    Location getPickupLocation() { return pickupLocation; }
    Location getReturnLocation() { return returnLocation; }
    LocalDate getStartDate() { return startDate; }
    LocalDate getEndDate() { return endDate; }
    List<Equipment> getEquipment() { return Collections.unmodifiableList(equipment); }
    ReservationStatus getStatus() { return status; }
    Vehicle getAssignedVehicle() { return assignedVehicle; }
    LocalDate getActualReturnDate() { return actualReturnDate; }
    double getTotalCost() { return totalCost; }

    // ── Setters (package-private, used by RentalService) ─────────────────────

    void setStatus(ReservationStatus status) { this.status = status; }
    void setAssignedVehicle(Vehicle vehicle) { this.assignedVehicle = vehicle; }
    void setActualReturnDate(LocalDate date) { this.actualReturnDate = date; }
    void setTotalCost(double cost) { this.totalCost = cost; }
}
