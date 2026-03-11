public class Subscriber implements MessageListener {
    private String subscriberId;
    private PubSubService pubSubService;

    public Subscriber(String subscriberId, PubSubService pubSubService) {
        this.subscriberId = subscriberId;
        this.pubSubService = pubSubService;
    }

    public String getSubscriberId() {
        return subscriberId;
    }

    public void subscribe(String topicName) {
        pubSubService.subscribe(topicName, this);
        System.out.println("[SUBSCRIBER] " + subscriberId + " subscribed to topic: " + topicName);
    }

    public void unsubscribe(String topicName) {
        pubSubService.unsubscribe(topicName, this);
        System.out.println("[SUBSCRIBER] " + subscriberId + " unsubscribed from topic: " + topicName);
    }

    @Override
    public void onMessage(Message message) {
        System.out.println("[" + subscriberId + "] Received: " + message.getContent() + 
                         " (from " + message.getPublisherId() + ")");
    }
}
