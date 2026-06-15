# Part III — High-Level Design

The LLD was one process. Production chat is **hundreds of gateways**
holding **100M long-lived WebSockets**, a sharded message store,
multi-region replication, push-fallback for offline devices, and the
Signal protocol layered on top.

Alex Xu's four steps.

## Chapter 13 — Step 1 recap

From Part I:
- 1M messages/sec at peak.
- 100M concurrent WebSocket connections per region.
- 2 PB/year of text storage.
- ~100-200 gateway nodes globally.

Dominant qualities: **HA, real-time, stateful, multi-device,
at-least-once, strict-order, E2E**.

## Chapter 14 — Step 2: propose the design

### 14.1 The architecture

<pre class="diagram">
                                           OUTBOUND
                                           ────────
   device ── WebSocket ──┐
                          ▼
                ┌─────────────────────┐
                │ Chat gateway        │ holds long-lived WS,
                │  (stateless,        │ does NO business logic
                │   500K conns each,  │
                │   ~200 instances    │
                │   globally)         │
                └─────┬───────────────┘
                       │ frames
                       ▼
                ┌────────────────────────┐
                │ Gateway registry       │  user → gateways
                │ (Redis: per region)    │  for live push
                └────────────────────────┘

                                           INBOUND
                                           ───────
   gateway receives "SEND" frame from Alice's device
                       │
                       ▼
                ┌────────────────────────┐
                │ Message service        │  validate, dedup,
                │ (stateless, sharded by │  assign seq, persist
                │  conversation_id)      │
                └────────┬───────────────┘
                         │ persist
                         ▼
                ┌────────────────────────┐    CDC      ┌────────────────────────┐
                │ Message store          │ ──────────▶ │ Read replicas /         │
                │ (Cassandra/DynamoDB,   │             │ Search indexes /        │
                │  sharded by conv_id,   │             │ Analytics               │
                │  clustered by seq DESC)│             └────────────────────────┘
                └────────────────────────┘
                         │ also: fire fan-out event
                         ▼
                ┌────────────────────────┐
                │ Fan-out worker         │  finds recipients'
                │                        │  gateways via registry,
                │                        │  pushes frames.
                │                        │  Offline → enqueues to
                │                        │  push tier
                └────────┬───────────────┘
                         │
            ┌────────────┴────────────────┐
            ▼                              ▼
   ┌───────────────────┐         ┌────────────────────┐
   │ Live recipients   │         │ Push tier          │
   │ (WS push)         │         │ (FCM / APNS)       │
   └───────────────────┘         └────────────────────┘
</pre>

**Reading the diagram, top to bottom (and split outbound/inbound):**

**Outbound** (delivering to a device that has a live WebSocket):
1. The **device's WebSocket** is connected to a chat gateway in
   its region — typically the closest by latency.
2. **The gateway holds the connection.** Hundreds of thousands of
   them per box. The gateway has no business logic; it just
   relays frames to/from the message service.
3. The **gateway registry** is a Redis cluster mapping `userId →
   {gatewayNode, deviceId}` for every active device. When the
   message service needs to push to a user, it consults the
   registry, finds the gateway(s), and forwards.

**Inbound** (a device sending a new message):
1. Gateway receives a `SEND` frame from Alice's device.
2. Frame is forwarded to the **message service**, which is sharded
   by `conversation_id`. The shard owning Alice's conversation
   validates membership, dedups by client-supplied message id,
   assigns the next `seq`, persists.
3. **Message store** is Cassandra-style (or DynamoDB) — sharded
   by `conversation_id` so all messages for a conversation live on
   one shard, clustered by `seq DESC` so "give me the latest 50"
   is a cheap scan.
4. The message service emits a fan-out event. **Fan-out workers**
   look up recipients in the gateway registry, push frames to live
   gateways, and enqueue push notifications for offline users.
5. **Push tier (FCM/APNS)** wakes up offline devices so they
   know to come fetch.

This architecture has five layers, each absorbing the failures of
the previous: gateways crash → clients reconnect; message service
sharded → one shard down doesn't kill the rest; CDC stream feeds
downstream consumers without coupling them; push tier is the
fallback for unreachable devices.

### 14.2 The WebSocket protocol

We define a small JSON-over-WebSocket protocol. **Frames** the
client sends:

```json
// SEND a message
{"type": "send", "clientMsgId": "uuid", "convId": "c123",
 "content": "<encrypted blob>"}

// READ acknowledgment
{"type": "read", "convId": "c123", "upToSeq": 42}

// TYPING indicator
{"type": "typing", "convId": "c123"}

// PING (heartbeat)
{"type": "ping"}
```

**Frames** the server sends:

```json
// ACK on a sent message
{"type": "ack", "clientMsgId": "uuid", "serverMsgId": "...", "seq": 43}

// New MESSAGE arriving
{"type": "msg", "convId": "c123", "serverMsgId": "...",
 "seq": 44, "senderId": "u9", "content": "<blob>", "sentAt": 1700000000}

// State transitions
{"type": "state", "messageId": "...", "state": "DELIVERED"}

// Presence change for someone you're chatting with
{"type": "presence", "userId": "u9", "online": true}
```

**Each frame is small (typically < 1 KB)**; protocol overhead is
tiny relative to media payloads (which use HTTP separately).

### 14.3 Data model

```text
conversations
  conv_id PK, type, title?, created_at, member_count
  sharded by conv_id

conversation_members
  conv_id, user_id, role, joined_at, last_read_seq
  PK (conv_id, user_id)
  sharded by conv_id

messages
  conv_id, seq BIGINT, server_msg_id, from_user_id,
  content_encrypted, sent_at
  PK (conv_id, seq)         ← clustered key
  partitioned by conv_id
  CLUSTERING ORDER BY seq DESC

delivery_state
  message_id, recipient_id, state, updated_at
  PK (message_id, recipient_id)
  sharded by message_id

idempotency
  user_id, client_msg_id → server_msg_id, seq
  TTL: 24h
  in Redis

gateway_registry
  user_id → [(gateway_id, device_id, last_ping)]
  in Redis, TTL refreshed by heartbeat

user_devices
  user_id, device_id, push_token, platform, last_active
```

**The most important index choice**: `messages` is clustered by
`seq DESC` within each `conv_id` partition. The dominant query is
"give me the latest N messages in conversation X" — which becomes
a cheap top-N scan of one partition. No global sort, no
cross-partition merge.

## Chapter 15 — Step 3: Deep dive — gateway design

The gateway is the most operationally interesting box.

### 15.1 Connection density

A modern server can hold:

```text
file descriptors per process     = 1M (with ulimit tuning)
epoll + non-blocking I/O         = O(1) per connection
keepalive bandwidth per conn     = ~50 bytes/min (heartbeats only)
memory per WebSocket connection  = ~16 KB (buffers + state)

→ 500K-1M concurrent WebSockets per beefy box (32 cores, 64 GB)
```

For 100M concurrent → **100–200 gateway boxes**.

### 15.2 Statelessness

The gateway holds the **socket** but no business state:

- It doesn't know who the user is chatting with.
- It doesn't store messages.
- It doesn't enforce any policy.

It's a **dumb relay**. This is what lets us treat it as cattle:
crash one, clients reconnect to another, no data lost.

### 15.3 The gateway registry

`gateway_registry` in Redis (or a shared CRDT-backed store) maps:

```text
user_id → list of (gateway_id, device_id, expires_at)
```

When a client connects to a gateway:
1. Gateway authenticates.
2. Gateway adds `(user_id, device_id) → gateway_id, expires_at = now + 60s`.
3. Gateway pings every 30s to refresh the TTL.

When a client disconnects:
1. Gateway removes the entry (or lets TTL expire).

When the message service needs to push to user U:
1. Look up U in the registry; get list of gateways.
2. Send the frame to each. The gateways relay to the device.

**TTL-based registration** means stale entries clean themselves up.
A crashed gateway's entries expire within 60s; clients reconnect to
a new gateway and re-register.

### 15.4 Heartbeats and reconnection

Every 30s the client sends a `ping`; server returns `pong`. If
either side misses 2 consecutive heartbeats (60s), it considers the
other dead and the client reconnects.

**Reconnection is the most common operation**, not a rare event. A
user closing their laptop lid for 5 minutes triggers reconnect on
reopen. The system must handle reconnection storms (e.g., after a
gateway restart).

### 15.5 Sticky routing (and why we don't bother)

A naive design would try to keep a user routed to the same gateway
across reconnects (for cache locality). **We don't** — gateways
are stateless, and the registry handles re-routing. Sticky routing
adds complexity for no gain.

## Chapter 16 — Step 3: Deep dive — ordering and seq

Two users in the same group both send at the same millisecond.
Whose message comes first?

### 16.1 The single-writer-per-shard model

The message store is sharded by `conv_id`. Each conversation lives
on exactly one shard. The shard assigns `seq` atomically:

```sql
INSERT INTO messages (conv_id, seq, ...) VALUES (?, ?, ...)
   RETURNING seq
```

Where `seq` is computed as `MAX(seq) + 1` for the partition. Since
all writers for one conversation go through one shard, ordering is
local — no distributed coordination needed.

### 16.2 What if the gateway sees client messages out of order?

The client's TCP / WebSocket provides ordering for messages from
the same connection. If a client has multiple devices, each sends
through its own connection; their messages arrive at the gateway
in some interleaving. **The message service picks an order** by
assigning `seq` in arrival order at the shard.

If two devices of the same user race to send in a 1:1 chat, one
gets `seq=10` and the other `seq=11`. The user's other device
sees both in `seq` order — fine.

### 16.3 Client-side display

Clients **always sort by `seq`**. Even if a "new message" frame
arrives before an earlier one (network reorder; rare), the client
sees `seq=11` then `seq=10`, sorts to put 10 first, and queues
display until the gap fills.

For very stale clients (offline for a day, missing 1000 messages),
the client does a pull on connect: `GET /messages?conv=X&afterSeq=Y`.
The server returns missing messages in `seq` order. Then live
deliveries continue.

## Chapter 17 — Step 3: Deep dive — group fan-out

For 1:1 chat, fan-out is trivial. For groups with millions of
members (e.g., a celebrity's broadcast list), it's the hard part.

### 17.1 Two models

| Model | How | Trade-off |
|---|---|---|
| **Write-time fan-out** | At send, write a copy per recipient to per-user inbox | Cheap reads (just read your inbox); writes amplify by N |
| **Read-time fan-out** | One copy per conversation; readers query the conversation | Cheap writes; reads scan conv |

For chat, **read-time fan-out is the default**:
- One copy of the message in `messages` table.
- Each member's client subscribes to that conversation.
- On read, the client queries by `(conv_id, seq)`.

For very large groups (>10K members), we add a **per-user unread
counter** projection (write-time), so the home screen "you have 12
unread chats" is cheap.

This is similar to News Feed's hybrid: small-fan-out → push;
large-fan-out → pull.

### 17.2 Big groups, hot conversations

A group of 50K members has 50K listeners — but only the ones
**currently online** matter. Live push goes to N online; others
get push notifications.

```text
ratio of online members at any moment ≈ 1-5%
   → 50K group, 500-2500 active listeners per send
```

500-2500 frames per send is manageable. The fan-out worker handles
this in parallel.

For mega-groups (the WhatsApp Communities case, hundreds of
thousands), the architecture introduces **sub-channels** — the
group is split into "rooms" and messages may be tiered. We won't
build this here; mention as an extension.

## Chapter 18 — Step 3: Deep dive — multi-device and offline

### 18.1 Multi-device

A user has 3 devices (phone, laptop, tablet). All three are in
the gateway registry. When Alice sends a message, the fan-out
worker pushes the frame to **all three of Bob's gateways**
(deduplicated by device, not user).

Each device tracks its own `last_read_seq` per conversation. The
user's apparent "I've read up to X" is the **max across all their
devices** — read on laptop means phone shows the read state too.

### 18.2 Multi-device sync

```text
Alice on Laptop:  marks msg 42 READ
                   ▼
                  sends `{"type":"read", "convId":..., "upToSeq":42}`
                   ▼
                  server updates conversation_members.last_read_seq
                   ▼
                  server pushes a `state` frame to all OTHER Alice devices
                   ▼
Alice on Phone:   updates its UI; the unread badge goes away
```

This is the multi-device sync pattern. The server is the source of
truth; devices are views.

### 18.3 Offline delivery

When a recipient is offline:

1. Message persists in `messages` (it's already there from the
   send).
2. Fan-out worker can't find them in the gateway registry.
3. Worker enqueues a push notification via FCM/APNS.
4. FCM/APNS wakes the device.
5. Device app launches, connects WebSocket, and pulls messages
   since its last known `seq`.

The **push payload is small** — just "Bob you have a new message
from Alice" (no body, for privacy). The actual message content
the app fetches over the WebSocket once connected.

### 18.4 The catch-up flow

When a user comes online after being away:

```text
device reconnects to gateway
   ▼
client sends `{"type":"sync", "conversations": [{convId, lastSeq}, ...]}`
   ▼
server responds with all messages where seq > lastSeq, per conv
   ▼
device renders catch-up; lives in steady-state from there
```

For a user offline 30 days who has 100K missed messages, the server
paginates — returns 200 at a time, client iterates. Most users have
few missed messages (we send notifications proactively).

## Chapter 19 — Step 3: Deep dive — at-least-once + dedup

At-least-once delivery means **the server may try to deliver the
same message twice** (network glitch, push retry, reconnect during
in-flight send).

### 19.1 Two layers of dedup

**Client-side dedup on receive.** Each message has a `serverMsgId`.
The client keeps a Bloom filter or set of recent IDs; duplicates are
silently dropped.

**Server-side dedup on send.** Each `SEND` frame carries a
`clientMsgId` (the device's UUID for that message). The server's
idempotency table maps `(userId, clientMsgId) → serverMsgId`. A
retry with the same `clientMsgId` returns the previously-issued
`serverMsgId` instead of issuing a new one.

Together: the user never sees a duplicate message, even though the
network or the service might have processed it twice.

### 19.2 Why not exactly-once

We can't *guarantee* exactly-once across an arbitrary client
network. We get effectively-exactly-once via at-least-once + dedup.

## Chapter 20 — Step 3: Deep dive — E2E encryption

### 20.1 The Signal protocol in brief

E2E encryption means the server **never sees plaintext**. The
Signal protocol (used by WhatsApp, Signal, Messenger's "Secret
Conversations"):

```text
1. Each device generates a long-term key pair.
2. Devices publish public keys to a key server.
3. To start chatting, Alice fetches Bob's public keys.
4. Alice & Bob negotiate per-session symmetric keys via X3DH
   (the initial handshake).
5. Each message is encrypted with a per-message symmetric key
   derived by the "double ratchet" (forward secrecy: leaking
   today's key doesn't expose yesterday's messages).
6. Server stores ciphertext only.
```

### 20.2 Implications for the architecture

| Feature | E2E impact |
|---|---|
| Search | Server can't index; clients index locally |
| Backup | Encrypted with a client-controlled key; cloud sees only ciphertext |
| Moderation | Server can't auto-detect bad content; relies on user reports |
| Push notifications | Body is "New message" — server doesn't know the content to put in the push |
| Group chat | Each member must encrypt to every other member (or use sender keys; see Signal spec) |

**For interviews, name the Signal protocol** ("double ratchet") and
say you'd use the open-source library. **Never roll your own
crypto.**

### 20.3 The privacy promise

The server holds:
- Conversation **metadata** (who's in it, when messages were sent).
- Message **ciphertext** (it can't decrypt).
- Device **public keys**.

The server does **not** hold:
- Message **plaintext**.
- Private keys.
- The ability to retroactively decrypt past messages.

This is what users mean when they say "WhatsApp is end-to-end
encrypted." The server is **trusted with metadata**, **not with
content**.

## Chapter 21 — Step 4: Wrap up

### 21.1 At 10× scale

10× = 10M msg/sec, 1B connections. Architecture shape unchanged;
more gateways, more shards.

### 21.2 At 100× scale

100× hits real operational limits — cross-region replication
becomes the dominant cost. We start running **per-region clusters**
with a sync layer for cross-region. Latency for cross-region
chats rises to 1-2s p99 (acceptable).

### 21.3 Failure modes

| Failure | Mitigation |
|---|---|
| Gateway crash | Clients reconnect to a different gateway; registry refreshes |
| Message-store shard down | Affected conversations pause; reads from replicas |
| Push provider (FCM/APNS) outage | Messages queue; users see them on next foreground |
| Network partition between client and gateway | Client buffers locally; sends on reconnect |
| Out-of-order arrival at the gateway | Server picks order via shard-local seq |
| Duplicate sends (client retry) | `clientMsgId` dedup |
| Stale gateway registry entries | TTL expires them |

### 21.4 What's out of scope

- **Voice/video calls** — WebRTC, SFUs, different transport.
- **Stickers/reactions UX** — client-side, not infra.
- **Anti-spam ML** — separate system over metadata.
- **Per-message TTL ("disappearing messages")** — feasible; adds
  a client-side timer + server-side delete schedule. Mention.

### 21.5 Trade-off summary

| Choice | Take | Pay |
|---|---|---|
| Stateless WS gateway | Easy to scale and replace | Registry lookups for routing |
| Shard by `conv_id` | Single-shard ordering | Hot conversations are hot shards |
| Per-conv monotonic seq | Trivial ordering | Per-conv writer concurrency cap |
| Read-time fan-out | Cheap writes for groups | Reads scan conv |
| Push tier for offline | Catches messages while phone is asleep | One more dependency |
| At-least-once + clientMsgId dedup | Never lose, never double | Dedup table is hot |
| Signal E2E | Strong privacy | No server-side search/moderation |
