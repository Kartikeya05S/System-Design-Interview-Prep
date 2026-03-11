public class Message {
    private String messageId;
    private String topicName;
    private String content;
    private long timestamp;
    private String publisherId;

    public Message(String topicName, String content, String publisherId) {
        this.messageId = generateMessageId();
        this.topicName = topicName;
        this.content = content;
        this.publisherId = publisherId;
        this.timestamp = System.currentTimeMillis();
    }

    public String getMessageId() {
        return messageId;
    }

    public String getTopicName() {
        return topicName;
    }

    public String getContent() {
        return content;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public String getPublisherId() {
        return publisherId;
    }

    private String generateMessageId() {
        return "MSG_" + System.nanoTime();
    }

    @Override
    public String toString() {
        return "Message{" +
                "id=" + messageId +
                ", topic=" + topicName +
                ", publisher=" + publisherId +
                ", content='" + content + '\'' +
                ", timestamp=" + timestamp +
                '}';
    }
}
