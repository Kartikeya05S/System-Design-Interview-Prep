/**
 * Request object for sending notifications
 */
public class NotificationRequest {
    private String recipient;               // Email, phone number, or device ID
    private NotificationChannel channel;    // EMAIL, SMS, or PUSH
    private String subject;                 // Optional
    private String messageBody;             // Mandatory

    public NotificationRequest(String recipient, NotificationChannel channel, String messageBody) {
        this.recipient = recipient;
        this.channel = channel;
        this.messageBody = messageBody;
        this.subject = null;
    }

    // Getters and Setters
    public String getRecipient() {
        return recipient;
    }

    public void setRecipient(String recipient) {
        this.recipient = recipient;
    }

    public NotificationChannel getChannel() {
        return channel;
    }

    public void setChannel(NotificationChannel channel) {
        this.channel = channel;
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

    public void setMessageBody(String messageBody) {
        this.messageBody = messageBody;
    }

    @Override
    public String toString() {
        return "NotificationRequest{" +
                "recipient='" + recipient + '\'' +
                ", channel=" + channel +
                ", subject='" + subject + '\'' +
                ", messageBody='" + messageBody + '\'' +
                '}';
    }
}
