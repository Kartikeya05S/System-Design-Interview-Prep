/**
 * Abstract base class for notification senders
 * Defines the contract for sending notifications via different channels
 */
public abstract class NotificationSender {
    protected NotificationChannel channel;

    public NotificationSender(NotificationChannel channel) {
        this.channel = channel;
    }

    /**
     * Send a notification via this channel
     * @param notification The notification to send
     * @throws NotificationSendingException if sending fails
     */
    public abstract void send(Notification notification) throws NotificationSendingException;

    /**
     * Validate the notification before sending
     * @param notification The notification to validate
     * @throws InvalidNotificationException if validation fails
     */
    public abstract void validate(Notification notification) throws InvalidNotificationException;

    /**
     * Get the channel this sender handles
     */
    public NotificationChannel getChannel() {
        return channel;
    }

    /**
     * Format notification for this channel (optional logging/formatting)
     */
    protected String formatMessage(Notification notification) {
        StringBuilder sb = new StringBuilder();
        
        if (notification.getSubject() != null && !notification.getSubject().isEmpty()) {
            sb.append("Subject: ").append(notification.getSubject()).append("\n");
        }
        
        sb.append("Message: ").append(notification.getMessageBody());
        return sb.toString();
    }
}
