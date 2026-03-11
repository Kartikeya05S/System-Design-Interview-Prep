/**
 * Implementation of Email notification sender
 */
public class EmailNotificationSender extends NotificationSender {

    public EmailNotificationSender() {
        super(NotificationChannel.EMAIL);
    }

    @Override
    public void validate(Notification notification) throws InvalidNotificationException {
        if (notification.getRecipient() == null || notification.getRecipient().isEmpty()) {
            throw new InvalidNotificationException("Email address is required");
        }

        if (!isValidEmail(notification.getRecipient())) {
            throw new InvalidNotificationException("Invalid email address: " + notification.getRecipient());
        }

        if (notification.getMessageBody() == null || notification.getMessageBody().isEmpty()) {
            throw new InvalidNotificationException("Email body is required");
        }
    }

    @Override
    public void send(Notification notification) throws NotificationSendingException {
        try {
            validate(notification);

            // Simulate email sending with potential failure
            simulateEmailSending(notification);

            // Mark as sent
            notification.setStatus(NotificationStatus.SENT);
            notification.setSentAt(System.currentTimeMillis());

            System.out.println("[EMAIL] Successfully sent to: " + notification.getRecipient());
        } catch (InvalidNotificationException e) {
            throw new NotificationSendingException("Email validation failed: " + e.getMessage());
        } catch (Exception e) {
            throw new NotificationSendingException("Email sending failed: " + e.getMessage());
        }
    }

    private void simulateEmailSending(Notification notification) throws NotificationSendingException {
        // Simulate occasional failures for demo
        if (Math.random() < 0.1) {  // 10% failure rate
            throw new NotificationSendingException("Email service temporarily unavailable");
        }

        // Simulate sending time
        try {
            Thread.sleep(50);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean isValidEmail(String email) {
        // Simple email validation
        return email.matches("^[A-Za-z0-9+_.-]+@(.+)$");
    }
}
