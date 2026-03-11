/**
 * Represents a single notification entity
 */
public class Notification {
    private String notificationId;           // Unique identifier
    private String recipient;                // Email, phone number, or device ID
    private NotificationChannel channel;     // EMAIL, SMS, or PUSH
    private String subject;                  // Optional
    private String messageBody;              // Mandatory
    private NotificationStatus status;       // Current status
    private long createdAt;                  // Creation timestamp
    private long sentAt;                     // Sent timestamp (if sent)
    private int retryCount;                  // Number of retry attempts
    private String errorMessage;             // Error message if failed
    private int maxRetries;                  // Maximum retry attempts

    public Notification(String recipient, NotificationChannel channel, String messageBody) {
        this.notificationId = generateNotificationId();
        this.recipient = recipient;
        this.channel = channel;
        this.messageBody = messageBody;
        this.subject = null;
        this.status = NotificationStatus.PENDING;
        this.createdAt = System.currentTimeMillis();
        this.retryCount = 0;
        this.maxRetries = 3;
    }

    private String generateNotificationId() {
        return "NOTIF-" + System.currentTimeMillis() + "-" + (int)(Math.random() * 10000);
    }

    // Getters and Setters
    public String getNotificationId() {
        return notificationId;
    }

    public String getRecipient() {
        return recipient;
    }

    public NotificationChannel getChannel() {
        return channel;
    }

    public String getSubject() {
        return subject;
    }

    public void setSubject(String subject) {
        this.subject = subject;
    }

    public String getMessageBody() {
        return messageBody;
    }

    public NotificationStatus getStatus() {
        return status;
    }

    public void setStatus(NotificationStatus status) {
        this.status = status;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public long getSentAt() {
        return sentAt;
    }

    public void setSentAt(long sentAt) {
        this.sentAt = sentAt;
    }

    public int getRetryCount() {
        return retryCount;
    }

    public void incrementRetryCount() {
        this.retryCount++;
    }

    public String getErrorMessage() {
        return errorMessage;
    }

    public void setErrorMessage(String errorMessage) {
        this.errorMessage = errorMessage;
    }

    public int getMaxRetries() {
        return maxRetries;
    }

    public void setMaxRetries(int maxRetries) {
        this.maxRetries = maxRetries;
    }

    /**
     * Check if notification can be retried
     */
    public boolean canRetry() {
        return retryCount < maxRetries;
    }

    @Override
    public String toString() {
        return "Notification{" +
                "id='" + notificationId + '\'' +
                ", recipient='" + recipient + '\'' +
                ", channel=" + channel +
                ", status=" + status +
                ", retryCount=" + retryCount +
                '}';
    }
}
