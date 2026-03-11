import java.util.*;
import java.util.concurrent.*;

public class Topic {
    private String topicName;
    private Queue<Message> messageQueue; // FIFO order
    private List<MessageListener> subscribers; // Thread-safe list
    private ExecutorService executorService;
    private final int THREAD_POOL_SIZE = 5;

    public Topic(String topicName) {
        this.topicName = topicName;
        this.messageQueue = new ConcurrentLinkedQueue<>();
        this.subscribers = Collections.synchronizedList(new ArrayList<>());
        this.executorService = Executors.newFixedThreadPool(THREAD_POOL_SIZE);
    }

    public String getTopicName() {
        return topicName;
    }

    public void subscribe(MessageListener listener) {
        if (!subscribers.contains(listener)) {
            subscribers.add(listener);
        }
    }

    public void unsubscribe(MessageListener listener) {
        subscribers.remove(listener);
    }

    public synchronized void publish(Message message) {
        messageQueue.offer(message);
        deliverMessageAsync(message);
    }

    private void deliverMessageAsync(Message message) {
        // Non-blocking, asynchronous delivery to all subscribers
        List<MessageListener> currentSubscribers = new ArrayList<>(subscribers);
        for (MessageListener subscriber : currentSubscribers) {
            executorService.submit(() -> {
                try {
                    subscriber.onMessage(message);
                } catch (Exception e) {
                    System.err.println("[ERROR] Failed to deliver message to subscriber: " + e.getMessage());
                }
            });
        }
    }

    public int getSubscriberCount() {
        return subscribers.size();
    }

    public int getMessageCount() {
        return messageQueue.size();
    }

    public void shutdown() {
        executorService.shutdown();
        try {
            if (!executorService.awaitTermination(5, TimeUnit.SECONDS)) {
                executorService.shutdownNow();
            }
        } catch (InterruptedException e) {
            executorService.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
