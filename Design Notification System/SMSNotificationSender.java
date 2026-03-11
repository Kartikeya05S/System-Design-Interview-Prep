/**
 * Implementation of SMS notification sender
 */
public class SMSNotificationSender extends NotificationSender {

    public SMSNotificationSender() {
        super(NotificationChannel.SMS);
    }

    @Override
    public void validate(Notification notification) throws InvalidNotificationException {
        if (notification.getRecipient() == null || notification.getRecipient().isEmpty()) {
            throw new InvalidNotificationException("Phone number is required");
        }

        if (!isValidPhoneNumber(notification.getRecipient())) {
            throw new InvalidNotificationException("Invalid phone number: " + notification.getRecipient());
        }

        if (notification.getMessageBody() == null || notification.getMessageBody().isEmpty()) {
            throw new InvalidNotificationException("SMS body is required");
        }

        // SMS has character limit
        if (notification.getMessageBody().length() > 160) {
            throw new InvalidNotificationException("SMS message exceeds 160 character limit");
        }
    }

    @Override
    public void send(Notification notification) throws NotificationSendingException {
        try {
            validate(notification);

            // Simulate SMS sending with potential failure
            simulateSMSSending(notification);

            // Mark as sent
            notification.setStatus(NotificationStatus.SENT);
            notification.setSentAt(System.currentTimeMillis());

            System.out.println("[SMS] Successfully sent to: " + notification.getRecipient());
        } catch (InvalidNotificationException e) {
            throw new NotificationSendingException("SMS validation failed: " + e.getMessage());
        } catch (Exception e) {
            throw new NotificationSendingException("SMS sending failed: " + e.getMessage());
        }
    }

    private void simulateSMSSending(Notification notification) throws NotificationSendingException {
        // Simulate occasional failures
        if (Math.random() < 0.15) {  // 15% failure rate
            throw new NotificationSendingException("SMS gateway error");
        }

        // Simulate sending time
        try {
            Thread.sleep(30);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean isValidPhoneNumber(String phoneNumber) {
        // Simple phone number validation (accepts 10 digits)
        return phoneNumber.matches("^[0-9]{10}$");
    }
}
