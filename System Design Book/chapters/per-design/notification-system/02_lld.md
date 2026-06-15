# Part II — Low-Level Design

The LLD is one process that accepts notification requests, dispatches
to per-channel senders, retries with back-off, and tracks status.
Three patterns earn their keep: **Factory** for picking the sender,
**Strategy** is implicit in the Sender interface, and **Observer-ish**
for status updates.

The repo's `Design Notification System/` folder is the LLD this
chapter walks.

## Chapter 5 — The six-step playbook

1. **Scope.** One-process notification service: accept request,
   render, dispatch async, retry, track status.
2. **Nouns.** `Notification`, `NotificationRequest`,
   `NotificationResponse`, `NotificationChannel`,
   `NotificationStatus`, `NotificationSender` (interface),
   `EmailSender`/`SMSSender`/`PushSender`/`InAppSender`,
   `NotificationSenderFactory`, `NotificationService`.
3. **Behaviors.** `service.sendAsync(request) → response` returns
   immediately with `PENDING`. Background thread pool delivers,
   updates status to `SENT` or `FAILED`. Retries with exponential
   back-off.
4. **Pattern.** Factory + Strategy (implicit in the Sender interface).
5. **API.** `sendAsync`, `getStatus`, `getNotificationDetails`,
   `getNotificationsByStatus`, `getStats`, `waitForCompletion`,
   `shutdown`.
6. **Hard part.** Async retry without dropping notifications; correct
   status tracking under concurrency.

## Chapter 6 — The class diagram

```text
                         NotificationRequest
                                  │
                                  ▼
                          NotificationService
                          (orchestrates everything)
                                  │
                                  │ submit task to thread pool
                                  ▼
                          ┌──────────────────┐
                          │ ExecutorService  │  ← background workers
                          │ (5 threads)      │
                          └────────┬─────────┘
                                   │
                                   ▼
                       NotificationSenderFactory
                       (factory by channel enum)
                                   │
            ┌──────────┬───────────┼───────────┬───────────┐
            ▼          ▼           ▼           ▼           ▼
       EmailSender SMSSender PushSender InAppSender (extensible)
            │          │           │           │
            ▼          ▼           ▼           ▼
       provider SDKs / HTTP calls / mocks

   Notification entity holds: id, recipient, channel, status,
       retryCount, errorMessage, ts, sentAt.
   NotificationChannel:    EMAIL, SMS, PUSH, IN_APP
   NotificationStatus:     PENDING, SENT, FAILED, RETRYING
```

**Reading the diagram, top to bottom.** Three layers do three things:

1. **Service layer** (`NotificationService`) is the single entry
   point. Validates the request, builds a `Notification` entity,
   submits delivery to a thread pool, returns immediately.
2. **Thread pool** runs the actual delivery on background threads.
   The caller never blocks on the third-party provider.
3. **Sender layer** is the Strategy abstraction — one concrete
   sender per channel, all implementing `send(notification)`.
   `NotificationSenderFactory` picks the right one based on the
   `channel` enum.

This separation is what makes the design extensible: adding a new
channel (Slack, webhook) is one new `Sender` class + one entry in
the factory. The service code doesn't change.

## Chapter 7 — Code walkthrough

### 7.1 The async dispatch

The heart of the design (from the repo):

```java
public NotificationResponse sendAsync(NotificationRequest request)
        throws InvalidNotificationException {

    validateRequest(request);                          // 1. validate

    Notification notification = new Notification(
        request.getRecipient(),
        request.getChannel(),
        request.getMessageBody());
    notification.setMaxRetries(maxRetries);
    if (request.getSubject() != null) {
        notification.setSubject(request.getSubject());
    }

    notificationHistory.put(notification.getNotificationId(),
                            notification);              // 2. record

    threadPool.submit(() -> sendWithRetry(notification)); // 3. dispatch

    NotificationResponse r = new NotificationResponse();
    r.setNotificationId(notification.getNotificationId());
    r.setStatus(NotificationStatus.PENDING);
    r.setSuccess(true);
    r.setMessage("Notification queued for delivery");
    return r;                                            // 4. return now
}
```

**Four steps in this method**, each significant:

1. **Validate.** Throw early if the request is malformed
   (`InvalidNotificationException`). Never enqueue garbage.
2. **Record.** Store the notification in history with `PENDING`
   status. This is what `getStatus` reads later.
3. **Dispatch.** Submit to the thread pool. The thread pool will
   call `sendWithRetry` on a background thread.
4. **Return now.** The caller gets `PENDING` immediately — no
   waiting on the provider.

This is the **fire-and-forget** pattern: the API call returns the
moment the work is *accepted*, not when it's *done*. The status
endpoint exists for callers that want to know later.

### 7.2 The retry loop

```java
private void sendWithRetry(Notification n) {
    NotificationSender sender =
        NotificationSenderFactory.createSender(n.getChannel());

    while (n.canRetry()) {
        try {
            sender.send(n);
            n.setStatus(NotificationStatus.SENT);
            n.setSentAt(System.currentTimeMillis());
            return;                                         // success
        } catch (NotificationSendingException e) {
            n.setErrorMessage(e.getMessage());
            n.incrementRetryCount();

            if (n.canRetry()) {
                n.setStatus(NotificationStatus.RETRYING);
                try {
                    Thread.sleep(retryDelayMs * n.getRetryCount());
                    // ↑ exponential-ish back-off (linear here; production
                    //   uses 2^attempt + jitter)
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            } else {
                n.setStatus(NotificationStatus.FAILED);
            }
        }
    }
}
```

**Three things to call out:**

1. **Status set to `SENT` on success.** The repo originally
   skipped this — the success path never set `SENT`, so
   `waitForCompletion` hung 15 seconds waiting for it. We fixed it.

2. **Back-off is multiplicative.** Each retry waits longer than
   the last. The repo uses linear; production uses
   `base * 2^attempt + random_jitter(0, base)` to spread retries
   from many failed clients.

3. **Interruption is the shutdown signal.** When the executor is
   being torn down, threads get interrupted; we propagate the flag
   and bail out cleanly.

### 7.3 The factory

```java
public class NotificationSenderFactory {
    public static NotificationSender createSender(NotificationChannel ch) {
        switch (ch) {
            case EMAIL:  return new EmailSender();
            case SMS:    return new SMSSender();
            case PUSH:   return new PushSender();
            case IN_APP: return new InAppSender();
            default:
                throw new IllegalArgumentException(
                    "Unsupported channel: " + ch);
        }
    }
}
```

A new channel = one new case. **At scale**, this becomes a Map:

```java
private final Map<NotificationChannel, Supplier<NotificationSender>> registry;

public NotificationSender createSender(NotificationChannel ch) {
    Supplier<NotificationSender> supplier = registry.get(ch);
    if (supplier == null) throw new IllegalArgumentException(...);
    return supplier.get();
}
```

The switch is fine for an LLD interview; the map is the production
form (more open to extension — register new channels at runtime).

### 7.4 The Sender interface

Each concrete sender implements:

```java
public interface NotificationSender {
    /**
     * Sends the notification. Throws on transient failure
     * (caller will retry); throws InvalidNotificationException on
     * permanent (caller will not retry).
     */
    void send(Notification notification)
        throws NotificationSendingException;
}
```

**Two exception types** matter:

- `NotificationSendingException` — transient (network glitch, 5xx
  from provider). Retryable.
- `InvalidNotificationException` — permanent (bad address, blocked
  user). Don't retry.

The retry loop only re-throws on the first; the second drains
through without retries (the caller sees it via status).

## Chapter 8 — Tracking status

The `notificationHistory` is a `ConcurrentHashMap<id, Notification>`.
Every update to a notification's status (the worker thread setting
`SENT`, etc.) updates the same object reference. The map's get
returns the latest state.

```java
public NotificationStatus getStatus(String id)
        throws InvalidNotificationException {
    Notification n = notificationHistory.get(id);
    if (n == null)
        throw new InvalidNotificationException("Notification not found");
    return n.getStatus();
}
```

This works at LLD scale (one process; ConcurrentHashMap handles
concurrent reads/writes). At production scale, status goes to a DB
keyed by `notificationId`, written by the worker on every status
change.

## Chapter 9 — Concurrency

Three races worth saying out loud:

| Race | LLD fix | HLD fix |
|---|---|---|
| Two threads dispatching the same notification | Each call creates a fresh `Notification` object; idempotency key prevents duplicate enqueue | Dedup table on the API tier |
| Status update during a read | `ConcurrentHashMap` + immutable enum reads (volatile-ish) | Status DB with atomic single-key writes |
| Worker reads notification mid-mutation | All mutation happens inside the worker thread; reader sees consistent state | Same model with row-level reads |

The repo uses `volatile`-style fields (no explicit declaration, but
the `ConcurrentHashMap.get` provides happens-before). For production
correctness we'd be explicit with volatile or use a versioned record.

## Chapter 10 — Testing

| Scenario | Assertion |
|---|---|
| Send notification, query status immediately | PENDING |
| Wait for delivery | SENT (or FAILED after maxRetries) |
| Mock sender throws once, succeeds | RETRYING then SENT; retryCount = 1 |
| Mock sender always throws | FAILED after maxRetries |
| Concurrent dispatch | No status corruption; all eventually SENT or FAILED |
| Shutdown mid-flight | Graceful drain; in-flight finishes, queued cancelled |

## Chapter 11 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Factory + Strategy for channels | New channels drop in cleanly | A small registry to maintain |
| `ExecutorService` for async | Simple, no extra infrastructure | Bounded by host capacity |
| `ConcurrentHashMap` history | Concurrent-safe at the map level | History grows unbounded — needs eviction in production |
| Exponential back-off | Doesn't pound a flaky provider | Slight delay before declaring failure |
| Throw on permanent | No useless retries | Caller has to know the difference |

## Chapter 12 — Wrap-up

Five things on the whiteboard:

1. **Service layer** validates and dispatches; **thread pool**
   delivers; **Sender layer** is the Strategy.
2. **Factory + Strategy** for channels; new channel = one class.
3. **Fire-and-forget API.** The caller returns immediately with
   `PENDING`.
4. **Retry with back-off** on transient failure; permanent
   exceptions don't retry.
5. **Hard part: status tracking under concurrency.** Solved by
   `ConcurrentHashMap` + per-notification mutations inside the
   worker thread.

The factory + the channel abstraction survive into HLD unchanged.
The thread pool becomes a fleet of Kafka workers; everything else
stays.
