import java.util.UUID;

class Payment {
    private final String paymentId;
    private final Booking booking;
    private final double amount;
    private PaymentStatus status;

    public Payment(Booking booking, double amount) {
        this.paymentId = UUID.randomUUID().toString();
        this.booking = booking;
        this.amount = amount;
        this.status = PaymentStatus.INITIATED;
    }

    public String getPaymentId() { return paymentId; }
    public Booking getBooking() { return booking; }
    public double getAmount() { return amount; }
    public PaymentStatus getStatus() { return status; }

    public void setStatus(PaymentStatus status) {
        this.status = status;
    }
}
