import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

class ParkingService {
    private final ParkingLot parkingLot;
    private final PricingStrategy pricingStrategy;
    private final Map<String, ParkingTicket> activeTickets;

    public ParkingService(ParkingLot parkingLot, PricingStrategy pricingStrategy) {
        this.parkingLot = parkingLot;
        this.pricingStrategy = pricingStrategy;
        this.activeTickets = new ConcurrentHashMap<>();
    }

    public ParkingTicket enter(Vehicle vehicle) {
        ParkingTicket ticket = parkingLot.parkVehicle(vehicle);
        if (ticket != null) {
            activeTickets.put(ticket.getTicketId(), ticket);
        }
        return ticket;
    }

    public ParkingTicket exit(String ticketId) {
        ParkingTicket ticket = activeTickets.remove(ticketId);
        if (ticket == null) {
            return null;
        }
        LocalDateTime exitTime = LocalDateTime.now();
        Duration duration = Duration.between(ticket.getEntryTime(), exitTime);
        double fee = pricingStrategy.calculateFee(ticket.getVehicle(), duration);
        ticket.closeTicket(exitTime, fee);
        parkingLot.releaseSpot(ticket);
        return ticket;
    }

    public Map<Integer, Map<SpotSize, Integer>> getAvailability() {
        return parkingLot.getAvailabilityByFloor();
    }
}
