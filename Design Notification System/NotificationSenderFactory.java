/**
 * Factory for creating appropriate notification senders based on channel
 */
public class NotificationSenderFactory {

    /**
     * Create and return appropriate sender for the given channel
     */
    public static NotificationSender createSender(NotificationChannel channel) {
        switch (channel) {
            case EMAIL:
                return new EmailNotificationSender();
            case SMS:
                return new SMSNotificationSender();
            case PUSH:
                return new PushNotificationSender();
            default:
                throw new IllegalArgumentException("Unsupported notification channel: " + channel);
        }
    }
}
