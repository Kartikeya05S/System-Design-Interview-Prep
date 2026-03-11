public class Publisher {
    private String publisherId;
    private PubSubService pubSubService;

    public Publisher(String publisherId, PubSubService pubSubService) {
        this.publisherId = publisherId;
        this.pubSubService = pubSubService;
    }

    public String getPublisherId() {
        return publisherId;
    }

    public void publish(String topicName, String content) {
        Message message = new Message(topicName, content, publisherId);
        pubSubService.publish(message);
    }
}
