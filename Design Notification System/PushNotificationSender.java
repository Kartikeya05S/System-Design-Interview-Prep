/**
 * Implementation of Push notification sender
 */
public class PushNotificationSender extends NotificationSender {

    public PushNotificationSender() {
        super(NotificationChannel.PUSH);
    }

    @Override
    public void validate(Notification notification) throws InvalidNotificationException {
        if (notification.getRecipient() == null || notification.getRecipient().isEmpty()) {
            throw new InvalidNotificationException("Device ID is required");
        }

        if (!isValidDeviceID(notification.getRecipient())) {
            throw new InvalidNotificationException("Invalid device ID: " + notification.getRecipient());
        }

        if (notification.getMessageBody() == null || notification.getMessageBody().isEmpty()) {
            throw new InvalidNotificationException("Push notification body is required");
        }
    }

    @Override
    public void send(Notification notification) throws NotificationSendingException {
        try {
            validate(notification);

            // Simulate push notification sending
            simulatePushSending(notification);

            // Mark as sent
            notification.setStatus(NotificationStatus.SENT);
            notification.setSentAt(System.currentTimeMillis());

            System.out.println("[PUSH] Successfully sent to device: " + notification.getRecipient());
        } catch (InvalidNotificationException e) {
            throw new NotificationSendingException("Push validation failed: " + e.getMessage());
        } catch (Exception e) {
            throw new NotificationSendingException("Push sending failed: " + e.getMessage());
        }
    }

    private void simulatePushSending(Notification notification) throws NotificationSendingException {
        // Simulate occasional failures
        if (Math.random() < 0.12) {  // 12% failure rate
            throw new NotificationSendingException("Device offline or push service unavailable");
        }

        // Simulate sending time
        try {
            Thread.sleep(40);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean isValidDeviceID(String deviceID) {
        // Simple device ID validation (hex format)
        return deviceID.matches("^[a-f0-9-]{36}$|^[a-f0-9]{64}$");
    }
}
