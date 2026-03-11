/**
 * Exception for notification sending failures
 */
public class NotificationSendingException extends Exception {
    private int retryCount;

    public NotificationSendingException(String message) {
        super(message);
        this.retryCount = 0;
    }

    public NotificationSendingException(String message, int retryCount) {
        super(message);
        this.retryCount = retryCount;
    }

    public int getRetryCount() {
        return retryCount;
    }
}
