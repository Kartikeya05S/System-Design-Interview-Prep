import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

class SeatLockService {
    private final int holdMinutes;

    public SeatLockService(int holdMinutes) {
        this.holdMinutes = holdMinutes;
    }

    public synchronized List<Seat> lockSeats(Show show, List<String> seatNumbers, User user, LocalDateTime now) {
        List<Seat> locked = new ArrayList<>();
        if (show == null || user == null || seatNumbers == null || seatNumbers.isEmpty()) {
            return locked;
        }

        Set<String> required = new HashSet<>(seatNumbers);
        for (Seat seat : show.getScreen().getSeats()) {
            if (!required.contains(seat.getSeatNumber())) {
                continue;
            }
            if (!seat.isAvailable(now)) {
                return new ArrayList<>();
            }
        }

        LocalDateTime expiresAt = now.plusMinutes(holdMinutes);
        for (Seat seat : show.getScreen().getSeats()) {
            if (required.contains(seat.getSeatNumber())) {
                seat.lock(user.getUserId(), expiresAt);
                locked.add(seat);
            }
        }
        return locked;
    }

    public synchronized void confirmSeats(List<Seat> seats, User user) {
        if (seats == null || user == null) {
            return;
        }
        for (Seat seat : seats) {
            if (user.getUserId().equals(seat.getLockedByUserId())) {
                seat.setStatus(SeatStatus.BOOKED);
            }
        }
    }

    public synchronized void releaseExpiredLocks(Show show, LocalDateTime now) {
        if (show == null) {
            return;
        }
        for (Seat seat : show.getScreen().getSeats()) {
            if (seat.getStatus() == SeatStatus.LOCKED && !seat.isLocked(now)) {
                seat.unlock();
            }
        }
    }
}
