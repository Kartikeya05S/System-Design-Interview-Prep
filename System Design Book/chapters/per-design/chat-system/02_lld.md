# Part II — Low-Level Design

A chat system's LLD is the **kernel** that runs in one process: in
a single-server prototype, in a desktop test, or as the per-shard
unit at production scale. We model the domain — users,
conversations, messages, delivery state — and the synchronous send
logic that ties them together.

## Chapter 5 — The six-step playbook

1. **Scope.** One-process chat server. In-memory storage. Supports
   1:1 and group conversations, sends, delivery state, ordering.
2. **Nouns.** `User`, `Device`, `Conversation`, `ConversationMember`,
   `Message`, `DeliveryState`, `ChatService`.
3. **Behaviors.** `service.send(userId, convId, content)`,
   `service.markRead(userId, convId, upToMessageId)`,
   `service.getMessages(convId, fromOffset)`,
   `service.createConversation(participants)`.
4. **Pattern.** **State pattern** for the delivery-state machine
   (SENT → DELIVERED → READ); **Observer** for live update fanout to
   subscribers.
5. **API.** Above + history pagination + presence.
6. **Hard part.** **Per-conversation ordering** under concurrent
   sends, especially in groups.

## Chapter 6 — The class diagram

```text
                    ┌────────────┐         ┌──────────────────┐
                    │ User       │◀────────│ Device           │ user has many
                    │ id, name   │         │ id, type, token  │
                    └─────┬──────┘         └──────────────────┘
                          │
                  member of (many-to-many)
                          ▼
                ┌──────────────────────────┐
                │ Conversation             │
                │  id, type (1:1 | group)  │
                │  members: [User]         │
                │  messages: [Message]     │
                │  nextSeq: long           │
                └─────────┬────────────────┘
                          │ owns ordered
                          ▼
                ┌──────────────────────────┐
                │ Message                  │
                │  id, conversation_id     │
                │  sender_id               │
                │  seq (per-conversation)  │
                │  content                 │
                │  sent_at                 │
                └─────────┬────────────────┘
                          │ each member has
                          ▼
                ┌──────────────────────────┐
                │ DeliveryState             │
                │  (conversation, message,  │
                │   member, state)          │
                │  state: SENT/DELIVERED/   │
                │         READ              │
                └──────────────────────────┘
```

**Reading the diagram.** Four entities and the relationships
between them:

1. **User** has one-to-many **Devices** (phone, laptop, tablet).
   Each device has its own push token but represents the same
   user.
2. **Conversation** is the central entity — has many members, owns
   a chronological list of messages, and **owns a monotonic `seq`
   counter**. Every new message gets the next `seq` for its
   conversation.
3. **Message** belongs to one Conversation. The `seq` is the
   ordering — clients display messages in `seq` order regardless of
   when they actually arrived.
4. **DeliveryState** is a row per `(message, member)` — tracks
   whether each recipient has SENT (server has it), DELIVERED
   (their device has it), or READ (they opened the chat). This is
   the data behind the blue ticks.

The conversation's `seq` is the **per-conversation logical clock**.
The actual wall-clock timestamps are advisory; `seq` is authoritative
for order.

## Chapter 7 — Code walkthrough

### 7.1 The `Message` entity

```java
public class Message {
    private final String messageId;          // UUID; unique globally
    private final String conversationId;
    private final long seq;                  // monotonic within conversation
    private final String senderId;
    private final String content;            // encrypted blob in production
    private final long sentAt;               // server timestamp
    private volatile DeliveryState deliveryState;
    // ... constructors, getters
}
```

Immutable except for `deliveryState`, which transitions through the
state machine. `seq` is what clients sort by; `messageId` is what
they reference for state updates.

### 7.2 The `Conversation` entity

```java
public class Conversation {
    private final String id;
    private final ConversationType type;     // ONE_ON_ONE or GROUP
    private final Set<String> memberIds;
    private final List<Message> messages = new ArrayList<>();
    private final AtomicLong nextSeq = new AtomicLong(0);
    private final Object writeLock = new Object();

    public Message addMessage(String senderId, String content, long sentAt) {
        synchronized (writeLock) {
            long seq = nextSeq.getAndIncrement();
            String mid = UUID.randomUUID().toString();
            Message m = new Message(mid, id, seq, senderId, content, sentAt);
            messages.add(m);
            return m;
        }
    }

    public List<Message> getMessagesAfter(long seq, int limit) {
        synchronized (writeLock) {
            int start = lowerBoundBySeq(seq);
            return new ArrayList<>(messages.subList(start,
                                    Math.min(start + limit, messages.size())));
        }
    }
}
```

**Three details:**

1. **`writeLock` is per-conversation.** Writes to different
   conversations are independent; the lock contention is only
   within a single conversation. This is the LLD's
   "shard-by-conversation" precursor.
2. **`nextSeq` is `AtomicLong` AND guarded by the lock.** Belt and
   suspenders — the lock orders the assignment of seq to messages,
   the AtomicLong ensures no skip if we ever loosen the lock.
3. **`getMessagesAfter` snapshots** under the same lock so readers
   see a consistent view.

### 7.3 The `ChatService` orchestrator

```java
public class ChatService {
    private final Map<String, Conversation> conversations = new ConcurrentHashMap<>();
    private final Map<String, List<MessageListener>> listenersByUser = new ConcurrentHashMap<>();

    public Message send(String senderId, String convId, String content) {
        Conversation c = conversations.get(convId);
        if (c == null || !c.isMember(senderId)) {
            throw new IllegalStateException("not a conversation member");
        }
        Message m = c.addMessage(senderId, content, now());
        fanOut(c, m);
        return m;
    }

    private void fanOut(Conversation c, Message m) {
        for (String memberId : c.getMemberIds()) {
            if (memberId.equals(m.getSenderId())) continue;
            List<MessageListener> ls = listenersByUser.getOrDefault(memberId, List.of());
            for (MessageListener l : ls) {
                deliveryPool.submit(() -> l.onMessage(m));
            }
        }
    }
}
```

**Four things:**

1. **Membership check.** A non-member can't send to a conversation.
2. **`addMessage` is the only mutation point.** Everything else
   reads.
3. **Fan-out to listeners, not to users.** A user may have multiple
   devices online; each is a separate listener.
4. **Async dispatch via thread pool** — fan-out doesn't block the
   sender. In group chats with 100 members, this matters.

### 7.4 The delivery state machine

```java
public enum DeliveryState {
    SENT,         // server has received & stored
    DELIVERED,    // recipient device has received
    READ;         // recipient has read

    public boolean canTransitionTo(DeliveryState next) {
        return next.ordinal() > this.ordinal();
    }
}
```

A simple monotonic state machine. `SENT → DELIVERED → READ` —
no going back. Two clients can both report DELIVERED at slightly
different times; the second's `canTransitionTo` returns false and
we keep the earlier state.

The state machine lives **per (message, recipient)** for 1:1, and
**per (message, member)** for groups. Each member can be in a
different state.

## Chapter 8 — Concurrency

Five races, each with a fix:

| Race | LLD fix | HLD equivalent |
|---|---|---|
| Two senders writing to same conversation | Per-conversation `writeLock` | Per-shard write coordination |
| Concurrent reads while a write is in flight | `synchronized (writeLock)` on reads too | Snapshot isolation per shard |
| Listener registration during fanout | `ConcurrentHashMap` of listener lists; snapshot at iteration | Same model with sharded listener registry |
| Delivery state regression | `canTransitionTo` check in the enum | Idempotent state writes |
| Out-of-order arrival on the client | Client sorts by `seq`, not arrival time | Same |

The key invariant: **for any conversation, message `seq`s are
strictly increasing, and clients sort by `seq`**. Even if Bob's
phone gets messages 5 and 7 before message 6 (network reorders),
his client knows to wait or queue.

## Chapter 9 — The send flow, end to end

```text
Alice's device → POST /send {convId, content}
       │
       ▼
ChatService.send(Alice, convId, content)
   1. Check Alice is a member
   2. conversation.addMessage(Alice, content)      [LOCKED]
      → assigns seq=42, mid=uuid
      → appends to in-memory list
      → returns Message m
   3. fanOut(conversation, m)
      → for each other member, submit deliver task to thread pool
       │
       ▼
deliveryPool worker:
   listener.onMessage(m)
   → if listener is Bob's WebSocket, push frame to Bob
   → record DeliveryState (Bob, m) = SENT (just persisted on the server)
   → Bob's device sends DELIVERED ack back
   → record DeliveryState (Bob, m) = DELIVERED
   → Bob opens app, reads
   → Bob's device sends READ ack
   → record DeliveryState (Bob, m) = READ
```

Each step is short and clear; the system's complexity is in
**doing this billions of times per day** with the right
guarantees.

## Chapter 10 — Testing

| Scenario | Assertion |
|---|---|
| Two users 1:1, A sends to B | B's listener fires; message has `seq=0` (first in convo) |
| Group of 3, A sends | B and C both receive; A doesn't (sender excluded) |
| 1000 concurrent sends to same conversation | All `seq` are unique and strictly increasing |
| 1000 concurrent sends to different conversations | No interference; each conv has its own seq sequence |
| B comes online with last_seen=10 | `getMessagesAfter(10, 100)` returns msgs 11–110 |
| B already saw msg 5 (state=READ); we try to set state=SENT | State stays READ |

## Chapter 11 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Per-conversation lock | Other conversations fully concurrent | Hot conversations serialize |
| `AtomicLong` + lock for seq | Both belt and suspenders | Tiny redundant check |
| Async fan-out | Sender doesn't block on slow recipients | Out-of-order arrival on listeners (clients sort by seq) |
| State machine per (msg, member) | Accurate group read receipts | Lots of state per message |
| In-memory listener registry | Fast lookup | Lost on process restart (HLD persists) |

## Chapter 12 — Wrap-up

Five things on the whiteboard:

1. **Four entities.** User, Conversation, Message, DeliveryState.
2. **Per-conversation monotonic `seq`** is the ordering authority.
3. **State pattern** for SENT → DELIVERED → READ.
4. **Per-conversation lock** for write coordination.
5. **Hard part:** strict per-conversation order under concurrent
   sends.

The class diagram survives the HLD trip. The in-memory `messages`
list becomes a sharded distributed log; `nextSeq` becomes a
per-shard counter; the lock becomes shard-local atomicity. Same
shape.
