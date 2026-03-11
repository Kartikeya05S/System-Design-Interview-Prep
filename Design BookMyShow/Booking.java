import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

class Booking {
    private final String bookingId;
    private final User user;
    private final Show show;
    private final List<Seat> seats;
    private BookingStatus status;
    private final LocalDateTime createdAt;

    public Booking(User user, Show show, List<Seat> seats) {
        this.bookingId = UUID.randomUUID().toString();
        this.user = user;
        this.show = show;
        this.seats = new ArrayList<>(seats);
        this.status = BookingStatus.CREATED;
        this.createdAt = LocalDateTime.now();
    }

    public boolean isSeatSelectionValid() {
        return seats != null && !seats.isEmpty();
    }

    public String getBookingId() { return bookingId; }
    public User getUser() { return user; }
    public Show getShow() { return show; }
    public List<Seat> getSeats() { return new ArrayList<>(seats); }
    public BookingStatus getStatus() { return status; }
    public LocalDateTime getCreatedAt() { return createdAt; }

    public void setStatus(BookingStatus status) {
        this.status = status;
    }
}
