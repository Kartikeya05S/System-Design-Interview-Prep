# Part II — Low-Level Design

The LLD here is the in-process broker. Useful for unit tests, local
development, embedded use cases, and as the kernel that scales up
into the distributed version. The repo's `Design Pub Sub System/`
folder is what this chapter walks.

## Chapter 5 — The six-step playbook

1. **Scope.** Single-process broker that holds topics in memory,
   accepts publishes, fans out to all current subscribers
   synchronously (or asynchronously, with a thread pool).
2. **Nouns.** `Topic`, `Message`, `Subscriber` (interface),
   `Publisher`, `PubSubService`.
3. **Behaviors.** `service.createTopic(name)`,
   `topic.subscribe(subscriber)`, `service.publish(topic, msg)`,
   `topic.unsubscribe(subscriber)`.
4. **Pattern.** **Observer** (subscribers register; publishers fire
   events; the broker fans out).
5. **API.** Above + `getStats(topic)`.
6. **Hard part.** Thread safety: subscribers can register or
   unregister while publishes are in flight.

## Chapter 6 — The class diagram

```text
                      ┌────────────────┐
                      │ PubSubService  │
                      │  topics: Map   │ ← topic name → Topic
                      │  createTopic() │
                      │  deleteTopic() │
                      │  publish()     │
                      │  subscribe()   │
                      └────────┬───────┘
                               │ owns many
                               ▼
                      ┌────────────────┐
                      │ Topic          │
                      │  name          │
                      │  subscribers   │ ← list of Subscribers
                      │  publish(msg)  │
                      │  subscribe(s)  │
                      └────────┬───────┘
                               │
                       ┌───────┴───────┐
                       ▼               ▼
                  Message       Subscriber (interface)
                                onMessage(Message)
```

**Reading the diagram, top to bottom.** Three classes, simple
ownership chain:

1. **`PubSubService`** is the facade — the single entry point for
   publishers and subscribers alike. It owns a registry of topics
   by name.
2. **`Topic`** owns its subscribers and is the actual fan-out
   point. `publish(msg)` calls `onMessage` on every subscriber.
3. **`Subscriber`** is the interface clients implement — one
   method, `onMessage(Message)`, called when a message arrives.

Notice what's *not* here: persistence, partitions, offsets,
consumer groups. **Those are HLD concepts**, not LLD. In one
process you don't need them — but you do need thread safety.

## Chapter 7 — Code walkthrough

### 7.1 `Message`

```java
public class Message {
    private final String topicName;
    private final String content;
    private final String publisherId;
    private final long timestamp;
    // ... constructors, getters
}
```

A simple immutable value object. Constructor sets every field;
no setters. Hashcode/equals on (`topicName`, `timestamp`,
`publisherId`, `content`).

### 7.2 `Subscriber` interface

```java
public interface Subscriber {
    void onMessage(Message message);
    String getSubscriberId();
}
```

One callback. Subscribers implement it however they want — print,
log, persist, forward.

### 7.3 `Topic`

```java
public class Topic {
    private final String name;
    private final List<Subscriber> subscribers = new CopyOnWriteArrayList<>();
    private final ExecutorService deliveryPool;
    private final AtomicInteger messageCount = new AtomicInteger(0);

    public void subscribe(Subscriber s) {
        subscribers.add(s);                              // O(n) but rare
    }

    public void unsubscribe(Subscriber s) {
        subscribers.remove(s);
    }

    public void publish(Message msg) {
        messageCount.incrementAndGet();
        // Snapshot of subscribers at publish time — new subscribers
        // added during this publish won't see THIS message.
        for (Subscriber s : subscribers) {
            deliveryPool.submit(() -> s.onMessage(msg));
        }
    }
}
```

**Three things to call out:**

1. **`CopyOnWriteArrayList`** for the subscriber list. Writes
   (subscribe/unsubscribe) copy the whole array; reads (the
   publish loop) iterate the current snapshot — lock-free. Right
   trade-off when reads (publishes) dominate writes (subscribes).
2. **Async delivery via thread pool.** Synchronous fan-out
   (calling `onMessage` directly in `publish`) would block the
   publisher on the slowest subscriber. Async with a thread pool
   decouples them.
3. **Snapshot semantics.** A subscriber added *during* a publish
   sees only the *next* message, not the current one. This is the
   trade-off `CopyOnWriteArrayList` makes — and it's the correct
   semantic for pub/sub.

### 7.4 `PubSubService`

```java
public class PubSubService {
    private final Map<String, Topic> topics = new ConcurrentHashMap<>();
    private final Object topicLock = new Object();

    public void createTopic(String name) {
        synchronized (topicLock) {
            topics.putIfAbsent(name, new Topic(name));
        }
    }

    public void publish(Message msg) {
        Topic t = topics.get(msg.getTopicName());
        if (t == null) {
            // optionally: auto-create on first publish
            throw new IllegalArgumentException("No such topic");
        }
        t.publish(msg);
    }

    public void subscribe(String topicName, Subscriber s) {
        Topic t = topics.get(topicName);
        if (t == null) throw new IllegalArgumentException("No such topic");
        t.subscribe(s);
    }
}
```

**`ConcurrentHashMap`** for the topic registry — concurrent gets
are lock-free. The `topicLock` synchronizes `createTopic` and
`deleteTopic` so they don't race with each other (publish wouldn't
notice anyway; it just reads).

### 7.5 Async vs sync delivery

The repo uses async (thread pool). For LLD interviews **either is
defensible**:

| Mode | Pros | Cons |
|---|---|---|
| **Sync** | Simple; subscriber sees messages in publish order | Publisher blocks on slowest subscriber |
| **Async** | Publisher doesn't block | Order across subscribers may differ from publish order; need backpressure |

Production-grade async needs **backpressure**: if the thread pool's
queue grows unbounded, OOM. Either bound the queue (rejecting
publishes when full) or apply per-subscriber rate limiting.

## Chapter 8 — Concurrency analysis

| Race | Fix |
|---|---|
| Two threads creating the same topic | `synchronized` + `putIfAbsent` |
| Subscriber registers mid-publish | `CopyOnWriteArrayList` — publishers iterate the pre-write snapshot |
| Subscriber unregisters mid-publish | Same; the snapshot publishers iterate still has them |
| Publish to nonexistent topic | Check + throw (race possible — topic could be deleted between check and use; rare, and the topic delete would be a no-op anyway) |
| Topic deletion mid-publish | Subscribers still get the in-flight messages; new publishes to deleted topic fail |

The deepest race here is "topic exists when we look it up, then
gets deleted, then we call publish on the deleted topic." With
async delivery, the messages are already on the queue; they get
delivered. With sync delivery and a check, we might call
`publish` on a topic that's just been deleted. **Either way is
acceptable** for our LLD; the delete is rare enough that the race
window doesn't matter.

## Chapter 9 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| `CopyOnWriteArrayList` for subscribers | Lock-free reads | Writes are O(n) — fine when subscribes are rare |
| Async delivery via thread pool | Decouples publisher from subscribers | Lose strict order across subscribers |
| `ConcurrentHashMap` for topics | Concurrent reads | Compound ops need explicit synchronization |
| No persistence | Simple, fast | Process restart = data loss (this is the LLD; HLD persists) |

## Chapter 10 — Wrap-up

Five things on the whiteboard:

1. **Three classes.** `PubSubService`, `Topic`, `Subscriber`.
2. **One signature pattern.** Observer.
3. **One concurrency tool.** `CopyOnWriteArrayList` for the
   subscriber list — lock-free reads, snapshot-on-write.
4. **One async dispatch.** Thread pool for delivery so publishers
   don't block.
5. **One named hard part.** Subscriber registration during publish
   — solved by snapshot semantics.

The class diagram survives into the HLD intact. The `Topic` becomes
a partitioned, persistent log; the `Subscriber` becomes a
consumer-group member; the `publish` becomes a write to the log.
The shape is the same.
