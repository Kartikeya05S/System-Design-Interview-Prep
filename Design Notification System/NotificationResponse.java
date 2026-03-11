/**
 * Response object returned after sending a notification
 */
public class NotificationResponse {
    private String notificationId;
    private NotificationStatus status;
    private boolean success;
    private String message;
    private long timestamp;

    public NotificationResponse() {
        this.timestamp = System.currentTimeMillis();
        this.success = false;
        this.status = NotificationStatus.PENDING;
    }

    // Getters and Setters
    public String getNotificationId() {
        return notificationId;
    }

    public void setNotificationId(String notificationId) {
        this.notificationId = notificationId;
    }

    public NotificationStatus getStatus() {
        return status;
    }

    public void setStatus(NotificationStatus status) {
        this.status = status;
    }

    public boolean isSuccess() {
        return success;
    }

    public void setSuccess(boolean success) {
        this.success = success;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public long getTimestamp() {
        return timestamp;
    }

    @Override
    public String toString() {
        return "NotificationResponse{" +
                "notificationId='" + notificationId + '\'' +
                ", status=" + status +
                ", success=" + success +
                ", message='" + message + '\'' +
                ", timestamp=" + timestamp +
                '}';
    }
}
