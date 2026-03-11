import java.util.UUID;

class Seat {
    private final String seatId;
    private final String seatNumber;
    private final SeatType seatType;
    private SeatStatus status;
    private String lockedByUserId;
    private java.time.LocalDateTime lockedUntil;

    public Seat(String seatNumber, SeatType seatType) {
        this.seatId = UUID.randomUUID().toString();
        this.seatNumber = seatNumber;
        this.seatType = seatType;
        this.status = SeatStatus.AVAILABLE;
        this.lockedByUserId = null;
        this.lockedUntil = null;
    }

    public String getSeatId() { return seatId; }
    public String getSeatNumber() { return seatNumber; }
    public SeatType getSeatType() { return seatType; }
    public SeatStatus getStatus() { return status; }
    public String getLockedByUserId() { return lockedByUserId; }
    public java.time.LocalDateTime getLockedUntil() { return lockedUntil; }

    public void setStatus(SeatStatus status) {
        this.status = status;
    }

    public boolean isLocked(java.time.LocalDateTime now) {
        return lockedUntil != null && lockedUntil.isAfter(now);
    }

    public boolean isAvailable(java.time.LocalDateTime now) {
        return status == SeatStatus.AVAILABLE && !isLocked(now);
    }

    public void lock(String userId, java.time.LocalDateTime until) {
        this.lockedByUserId = userId;
        this.lockedUntil = until;
        this.status = SeatStatus.LOCKED;
    }

    public void unlock() {
        this.lockedByUserId = null;
        this.lockedUntil = null;
        this.status = SeatStatus.AVAILABLE;
    }
}
