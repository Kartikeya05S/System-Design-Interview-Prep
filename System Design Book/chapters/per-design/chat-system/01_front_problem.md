<div class="title-page">
<div class="title">Chat System</div>
<div class="subtitle">A Complete System Design — LLD to Production HLD (WhatsApp / Messenger)</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

A chat system is the **most-asked HLD interview** at consumer
product companies. Despite the deceptive simplicity of its surface
(two users, a text message, a blue tick), the engineering inside is
the canonical **stateful, real-time, multi-device, partition-tolerant**
problem of the modern era — combining everything: WebSocket gateways
at the edge, ordered persisted messages in the middle, push-fallback
at the egress, and end-to-end encryption layered on top.

This book takes a chat system from the simplest possible LLD (one
process, in-memory) to the production architecture that delivers a
billion messages a day across a billion devices.

Two ladders:

- **The LLD ladder.** A `User`, a `Conversation`, a `Message`, an
  in-memory ordered store, a synchronous "send" that updates both
  participants' views.
- **The HLD ladder.** Stateless WebSocket gateways holding 1M
  connections each, a sharded message store keyed by conversation,
  per-conversation monotonic sequence numbers, Redis registries
  mapping users to gateways, dedup tables for idempotent retries,
  push fallback via FCM/APNS, and the Signal protocol for E2E
  encryption.

Each rung of the HLD ladder solves one of the *real* hard problems
of a chat system: ordering, presence, group fan-out, multi-device
sync, offline delivery, exactly-once-feeling delivery, and keeping
all of that working at billion-user scale.

Alex Xu's 4-step framework for the HLD half; the 6-step LLD playbook
for the LLD half.

# Part I — The Problem

## Chapter 1 — What a chat system actually does

The user experience is deceptively simple:

```text
Alice opens her chat with Bob, types "hey", hits send.
   ▼
Bob's phone vibrates. He opens the app. The message is there.
Alice's screen shows a single tick (sent), then double (delivered),
then blue (read).
```

The system that delivers this:

1. **Routes** the typed message from Alice's phone to Bob's phone
   in under half a second (median).
2. **Persists** it durably, so Bob can read it tomorrow if he's
   asleep tonight.
3. **Orders** it correctly with any other messages from Alice or to
   Bob (real or new), so the conversation reads chronologically.
4. **Acknowledges** it back to Alice through a state machine —
   sent → delivered → read.
5. **Survives** Bob being offline, online on three devices, in
   airplane mode, on slow Wi-Fi, on a different continent.
6. **Encrypts** the content end-to-end so the server, the network,
   and any attacker who snoops never sees plaintext.
7. **Works for group chats** where Alice sends "hey" to a group of
   50 people and 50 deliveries fan out cleanly.
8. **Handles "typing..."** indicators, online/offline status, and
   read receipts — all of which are themselves real-time events.

That's the *easy* version. The hard version adds **billions of
concurrent users**, **multiple devices per user**, **calls and
video on top**, **anti-abuse / spam detection**, and **regulatory
compliance** in 100+ countries.

We focus on the messaging core in this book.

### Where chat lives in the system landscape

```text
   device A ─── WebSocket ───┐                          ┌─── WebSocket ─── device B
                              │                          │
                              ▼                          ▼
                       ┌──────────────────┐      ┌──────────────────┐
                       │ Chat gateway     │      │ Chat gateway     │
                       │ (US east)        │      │ (Europe)         │
                       └────────┬─────────┘      └────────┬─────────┘
                                │                          │
                                ▼                          ▼
                       ┌──────────────────────────────────────────┐
                       │ Message service (shared)                  │
                       │ Conversation-sharded storage              │
                       └───────────────────────────────────────────┘
                                          │
                                          ▼
                            ┌────────────────────────────┐
                            │ FCM/APNS for offline push  │
                            └────────────────────────────┘
```

**Reading the diagram.** Two devices in different regions both
hold long-lived WebSocket connections to their nearest gateway.
The gateway is the **edge** — it terminates the WebSocket but
holds no business logic. All real state lives in the **message
service**, sharded by `conversation_id`. When a recipient is
offline, the message persists in the store and a push notification
goes via FCM (Android) or APNS (iOS) to wake the device.

This split — **stateless edge with sharded state behind** — is the
architectural skeleton of every modern chat system: WhatsApp, Signal,
Telegram, Messenger, iMessage. The exact technologies vary; the
shape is identical.

## Chapter 2 — Clarifying requirements (Alex Xu, Step 1)

### Functional requirements

**Must-have**

- **1:1 messaging** — Alice sends a message to Bob; Bob receives it.
- **Group messaging** — N participants; everyone gets every message.
- **Delivery state** — sent / delivered / read (the blue-tick ladder).
- **Offline delivery** — Bob gets messages he missed when he was
  offline.
- **Multiple devices per user** — phone + laptop + tablet, all in
  sync.
- **Strict ordering within a conversation** — messages appear in the
  correct order, always.
- **Presence** — online / offline / "last seen at" indicators.
- **Typing indicators** — Alice typing... Bob sees "Alice is typing".

**Should-have**

- **Read receipts** — Alice sees when Bob has read her message.
- **Media** — photos, videos, voice notes, files. (Sent via a
  separate media service; chat carries the URL.)
- **Push notifications** — when offline, the OS wakes the app.
- **Message edits / deletes** — Alice realizes she meant "hello",
  fixes it; Bob's client updates.

**Nice-to-have (out of scope here)**

- Voice / video calling — different transport (WebRTC, SFUs).
- Stickers / GIFs / reactions — UX, not architecture.
- Bots / business accounts.
- Multi-platform message export.

### Non-functional requirements

| Quality | Target |
|---|---|
| **Latency (active users in same region)** | p99 < 500 ms send → receive |
| **Latency (different regions)** | p99 < 2 sec |
| **Availability** | 99.99% — chat down is a top-tier outage |
| **Durability** | No message lost after server ack |
| **Concurrent connections** | 100M peak globally |
| **Throughput** | 1M messages/sec at peak |
| **Ordering** | **Strict per-conversation order** |
| **Delivery semantics** | At-least-once + client-side dedup |
| **Privacy** | E2E encryption (Signal protocol); server never sees plaintext |

The two dominant qualities:

> *"This is a high-availability, real-time, stateful, multi-device
> system with at-least-once delivery, strict per-conversation
> ordering, and end-to-end encryption."*

Memorize that sentence. Every later decision rounds back to one of
those phrases — **high-availability, real-time, stateful,
multi-device, at-least-once, strict-order, E2E**.

### Assumptions

1. **Identity is upstream.** We get a `userId` already authenticated.
2. **Devices have stable identifiers** issued by the chat service.
3. **Media is separate.** A photo upload goes to a media service
   first; chat carries the resulting URL.
4. **NTP-synchronized clocks** within ~100 ms.
5. **A "conversation"** is a 1:1 or group; both share the same model.

### Out of scope

| Excluded | Why |
|---|---|
| Voice / video calls | Different protocol stack (WebRTC) |
| Server-side search of chat content | Impossible with E2E encryption; clients index locally |
| Bot framework | Distinct product surface |
| Server-side spam classification | Hard with E2E; relies on user reports + ML on metadata |

## Chapter 3 — Back-of-envelope estimation

### The first number: messages per second

```text
DAU                       = 500,000,000
messages / user / day      = 50          (typical for active app users)
total messages / day       = 25 billion
average per second         = 25B / 86,400 ≈ 290,000/sec
peak factor (3-4×)         → 1,000,000/sec
```

**1M messages/sec at peak.**

### The second number: concurrent connections

Active users keep their app open for hours at a time. Each open app
holds one WebSocket per device:

```text
average concurrent online users = 200M
average devices per user        = 1.2
concurrent WebSocket connections = 240M
peak (events, time of day)       ≈ 100M peak in any region
```

**100M concurrent WebSockets per region** — this is the gateway-tier
sizing constraint, not the messaging throughput.

### The third number: storage

```text
messages per day        = 25B
avg message size        = 200 B (text + metadata; media is separate)
ingress per day         = 5 TB/day
total messages / year   = ~10T messages
storage / year          = ~2 PB (text + indexes)
```

**~2 PB per year** of text — manageable on sharded distributed
storage. Media (photos, videos) lives in object storage and dwarfs
this by 10–100×; we treat it separately.

### The fourth number: gateway connection density

A modern Linux server with tuned kernel + epoll can hold:

```text
WebSocket connections per gateway = ~500K-1M per box
```

For 100M concurrent global → **~100-200 gateway nodes** worldwide.

### What the numbers tell us

- **The gateway tier is its own world** — designed around 1M
  concurrent connections, not throughput.
- **Message throughput is high but tractable** — 1M msg/sec across
  10K conversation shards = 100 msg/sec per shard. Trivial.
- **Storage grows steadily** — 2 PB/year of text needs a real
  storage strategy (sharded Cassandra, ScyllaDB, or DynamoDB).
- **Real bottleneck**: gateway connection density + per-conversation
  hot partitions in groups with millions of members.

These four observations decide the architecture.

## Chapter 4 — One sentence

> *"We're building a real-time messaging system that delivers 1M
> messages/sec to 100M concurrent connections per region, with
> strict per-conversation ordering, at-least-once + dedup delivery,
> offline persistence with push wake-ups, and the Signal protocol
> for end-to-end encryption."*

That's the design.
