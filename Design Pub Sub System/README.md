# Pub/Sub System - Low Level Design

A minimal but complete Publisher-Subscriber system that demonstrates asynchronous, non-blocking message delivery with support for multiple topics, publishers, and subscribers.

## Features

✅ **Multiple Topics Support**  
✅ **Multiple Publishers** can publish to any topic  
✅ **Multiple Subscribers** can subscribe to one or more topics  
✅ **FIFO Message Delivery** in the order messages were published  
✅ **Asynchronous, Non-Blocking Delivery** using thread pools  
✅ **Fire-and-Forget Model** no retries or acknowledgments  
✅ **Thread-Safe Operations** for concurrent publishers/subscribers  
✅ **Scalable Design** efficiently handles many concurrent operations  

## Architecture

### Core Classes

| Class | Responsibility |
|-------|-----------------|
| `PubSubService` | Main orchestrator managing topics, publishers, and subscribers |
| `Topic` | Represents a topic; maintains message queue and subscribers |
| `Message` | Encapsulates published message with metadata |
| `Publisher` | Creates and publishes messages to topics |
| `Subscriber` | Subscribes to topics and receives messages via listener pattern |
| `MessageListener` | Interface for receiving async message notifications |

### Design Patterns Used

1. **Observer Pattern**: Subscribers are notified via `MessageListener` interface
2. **Factory Pattern**: `PubSubService` creates and manages topics
3. **Thread Pool Pattern**: `ExecutorService` provides async, non-blocking delivery
4. **Queue Pattern**: `ConcurrentLinkedQueue` ensures FIFO message ordering

### Message Flow

```
Publisher.publish()
    ↓
PubSubService.publish()
    ↓
Topic.publish() → Add to Queue (FIFO)
    ↓
Topic.deliverMessageAsync()
    ↓
ExecutorService (Thread Pool)
    ↓
Subscriber.onMessage()
```

### Key Design Decisions

| Aspect | Decision | Rationale |
|--------|----------|-----------|
| **Async Delivery** | ExecutorService with fixed thread pool | Non-blocking, prevents publisher slowdown |
| **Message Ordering** | ConcurrentLinkedQueue (FIFO) | Guarantees order within each topic |
| **Concurrency** | ConcurrentHashMap, synchronized collections | Thread-safe without bottlenecks |
| **Fire-and-Forget** | No retries or acknowledgments | Simple, fast, predictable behavior |
| **Thread Safety** | Multiple synchronized operations | Prevents race conditions |

## Usage

Compile all Java files:
```bash
javac *.java
```

Run the demo:
```bash
java PubSubDemo
```

## Sample Flow

```java
// Initialize service
PubSubService pubSubService = new PubSubService();

// Create topic
pubSubService.createTopic("sports");

// Create publisher and subscriber
Publisher pub = new Publisher("Pub-1", pubSubService);
Subscriber sub = new Subscriber("Sub-1", pubSubService);

// Subscribe to topic
sub.subscribe("sports");

// Publish message (async delivery)
pub.publish("sports", "India won!");

// Subscriber receives: "[Sub-1] Received: India won! (from Pub-1)"
```

## Functional Requirements Coverage

| Requirement | Implementation |
|-------------|-----------------|
| Multiple topics | `Map<String, Topic>` in PubSubService |
| Multiple publishers | Any number of `Publisher` instances |
| Multiple subscribers | `List<MessageListener>` per topic |
| FIFO message delivery | `ConcurrentLinkedQueue` in Topic |
| Asynchronous delivery | `ExecutorService` with thread pool |
| Fire-and-forget model | No error callbacks or retries |

## Non-Functional Requirements Coverage

| Requirement | Implementation |
|-------------|-----------------|
| **Modularity** | Clear separation: Service → Topic → Message → Listener |
| **Scalability** | Thread pool, non-blocking async, concurrent collections |
| **Extensibility** | Easy to add persistence, retries via new Transaction wrapper |
| **Reliability** | FIFO guarantees, synchronized operations, consistent state |

## Extension Points

### Adding Message Persistence
```java
public class PersistedTopic extends Topic {
    private Database db;
    
    @Override
    public void publish(Message message) {
        super.publish(message);
        db.save(message); // Persist after delivery
    }
}
```

### Adding Delivery Retries
```java
public class ReliableMessageListener implements MessageListener {
    private int maxRetries = 3;
    
    @Override
    public void onMessage(Message message) {
        for (int attempt = 0; attempt < maxRetries; attempt++) {
            try {
                processMessage(message);
                return;
            } catch (Exception e) {
                if (attempt == maxRetries - 1) throw e;
            }
        }
    }
}
```

### Adding Message Filtering
```java
public class FilteredSubscriber extends Subscriber {
    private Predicate<Message> filter;
    
    @Override
    public void onMessage(Message message) {
        if (filter.test(message)) {
            super.onMessage(message);
        }
    }
}
```

## Performance Characteristics

- **Publish**: O(1) + async delivery
- **Subscribe**: O(1)
- **Memory**: O(topics × subscribers + messages queued)
- **Concurrency**: Thread pool allows hundreds of concurrent operations

## Limitations (For Minimal Design)

- No message persistence (lost on shutdown)
- No delivery guarantees or retries
- No message TTL (time-to-live)
- No topic access control
- No message filtering/routing

These can all be added without changing core classes.

## Testing

Run `PubSubDemo.java` which includes:
1. Single topic with multiple subscribers
2. Multiple topics with different subscribers
3. Multiple publishers to same topic
4. Subscriber unsubscribe
5. FIFO message ordering
6. Non-blocking delivery verification
