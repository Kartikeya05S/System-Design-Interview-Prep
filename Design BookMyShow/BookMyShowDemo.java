import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;

class BookMyShowDemo {
    public static void main(String[] args) {
        User user = new User("Ria", "ria@example.com", "9999999999");
        Movie movie = new Movie("Inception", "English", "Sci-Fi", Duration.ofMinutes(148));
        Theatre theatre = new Theatre("CityPlex", "Delhi");
        Screen screen = new Screen("Audi 1");
        screen.addSeat(new Seat("A1", SeatType.REGULAR));
        screen.addSeat(new Seat("A2", SeatType.REGULAR));
        theatre.addScreen(screen);

        Show show = new Show(movie, screen, LocalDateTime.now().plusHours(2), LocalDateTime.now().plusHours(4));

        SeatLockService lockService = new SeatLockService(10);
        List<String> requestedSeats = Arrays.asList("A1", "A2");
        List<Seat> lockedSeats = lockService.lockSeats(show, requestedSeats, user, LocalDateTime.now());
        if (lockedSeats.isEmpty()) {
            System.out.println("Seats not available. Try again.");
            return;
        }

        Booking booking = new Booking(user, show, lockedSeats);
        Payment payment = new Payment(booking, 500.0);
        payment.setStatus(PaymentStatus.SUCCESS);
        booking.setStatus(BookingStatus.CONFIRMED);
        lockService.confirmSeats(lockedSeats, user);

        System.out.println("Booking confirmed: " + booking.getBookingId());
        System.out.println("Payment status: " + payment.getStatus());
    }
}
