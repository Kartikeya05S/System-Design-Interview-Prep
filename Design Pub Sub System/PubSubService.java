import java.util.*;
import java.util.concurrent.*;

public class PubSubService {
    private Map<String, Topic> topics; // topic name -> Topic
    private final Object topicLock = new Object();

    public PubSubService() {
        this.topics = new ConcurrentHashMap<>();
    }

    public void createTopic(String topicName) {
        synchronized (topicLock) {
            if (!topics.containsKey(topicName)) {
                topics.put(topicName, new Topic(topicName));
                System.out.println("[SERVICE] Topic created: " + topicName);
            }
        }
    }

    public void deleteTopic(String topicName) {
        synchronized (topicLock) {
            Topic topic = topics.remove(topicName);
            if (topic != null) {
                topic.shutdown();
                System.out.println("[SERVICE] Topic deleted: " + topicName);
            }
        }
    }

    public void publish(Message message) {
        Topic topic = topics.get(message.getTopicName());
        if (topic == null) {
            System.out.println("[ERROR] Topic not found: " + message.getTopicName());
            return;
        }
        topic.publish(message);
        System.out.println("[PUBLISHER] " + message.getPublisherId() + " published to " + 
                         message.getTopicName() + ": " + message.getContent());
    }

    public void subscribe(String topicName, MessageListener listener) {
        Topic topic = topics.get(topicName);
        if (topic == null) {
            System.out.println("[ERROR] Topic not found: " + topicName);
            return;
        }
        topic.subscribe(listener);
    }

    public void unsubscribe(String topicName, MessageListener listener) {
        Topic topic = topics.get(topicName);
        if (topic != null) {
            topic.unsubscribe(listener);
        }
    }

    public int getTopicCount() {
        return topics.size();
    }

    public int getSubscriberCount(String topicName) {
        Topic topic = topics.get(topicName);
        return topic != null ? topic.getSubscriberCount() : 0;
    }

    public int getMessageCount(String topicName) {
        Topic topic = topics.get(topicName);
        return topic != null ? topic.getMessageCount() : 0;
    }

    public void displayStatus() {
        System.out.println("\n=== PubSubService Status ===");
        System.out.println("Total Topics: " + getTopicCount());
        for (String topicName : topics.keySet()) {
            Topic topic = topics.get(topicName);
            System.out.println("  Topic: " + topicName + 
                             " | Subscribers: " + topic.getSubscriberCount() + 
                             " | Messages: " + topic.getMessageCount());
        }
        System.out.println();
    }

    public void shutdown() {
        for (Topic topic : topics.values()) {
            topic.shutdown();
        }
        topics.clear();
        System.out.println("[SERVICE] PubSubService shut down");
    }
}
