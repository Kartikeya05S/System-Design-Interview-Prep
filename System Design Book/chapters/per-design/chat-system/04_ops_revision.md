# Part IV — Operations

## Chapter 22 — Failure modes in detail

### 22.1 Gateway crash with 500K live connections

**Detection.** Gateway's health-check fails; load balancer stops
routing new connections to it.

**Mitigation:**
1. **The 500K open WebSockets drop.** Clients see the disconnect.
2. **Clients reconnect** (exponential back-off, randomized) to other
   gateways.
3. **Registry entries from the dead gateway expire** in 60s (TTL).
4. **Messages buffered server-side** during the disconnect get
   delivered on reconnect.

**Worst case.** Affected clients see a 5–30 second hiccup. New
messages are not lost (they persist server-side; pushed on
reconnect). **The fundamental design property: gateways are
disposable.**

### 22.2 Message-store shard failover

**Scenario.** Cassandra/DynamoDB shard holding 1M conversations
loses its primary. Failover takes 10–30s.

**Detection.** Writes to affected conversations timeout.

**Mitigation:**
1. **Reads continue** from replicas (slightly stale; acceptable).
2. **Writes pause** for ~30s while failover completes.
3. **Clients see "sending..." spinner** for in-flight sends; the
   client retries with the same `clientMsgId`, which gets
   deduplicated on the new primary.
4. **No messages lost** (writes weren't acknowledged before failure).

### 22.3 Push provider outage (FCM/APNS goes down)

**Scenario.** FCM has a regional outage. Offline iOS users on
APNS unaffected, but Android users in that region get no push
notifications.

**Detection.** FCM API success rate drops.

**Mitigation:**
1. **Mark messages with `push_pending`** instead of `push_sent`.
2. **Retry queue** drains when FCM recovers.
3. **Users see messages on next app foreground** (they pull on
   open, not relying on push).

The system **degrades to "open the app to see new messages"** —
acceptable; the app stays functional.

### 22.4 Storm of typing indicators

**Scenario.** 100K users in a single popular group, half of them
typing at once.

**Detection.** Typing-indicator broadcast rate spikes.

**Mitigation:**
1. **Throttle typing events server-side** — at most one per
   (user, conv) per 5 seconds.
2. **Coalesce on the client** — show "Alice + 23 others typing"
   not 24 names.
3. **Drop typing events under load** — they're advisory, not
   critical. Better to drop than degrade message delivery.

## Chapter 23 — Monitoring

### 23.1 Golden signals (per region)

| Signal | Threshold |
|---|---|
| Send latency p99 | < 500 ms |
| Receive latency p99 | < 500 ms |
| Gateway connection count | < 80% of capacity |
| Reconnection rate | < 5% of users per minute |
| Push delivery rate (FCM/APNS) | > 99% |
| Message-store p99 write | < 50 ms |

### 23.2 Per-conversation metrics (aggregated, anonymized)

| Metric | Why |
|---|---|
| Messages per second per shard | Hot-conversation detection |
| Sub-shard imbalance | Shard rebalancing |
| Read-receipt lag | UX visibility |
| Group fan-out time | Big-group health |

### 23.3 Privacy-respecting analytics

We measure **metadata only** — never message content. Acceptable:

- Number of messages per user per day (anonymized).
- Conversation member count distribution.
- Latency histograms.

Not acceptable:

- Content of any message.
- Topic / keyword extraction.

This is **a hard line** in the privacy contract.

## Chapter 24 — Capacity planning

### 24.1 Scale drivers

| Component | Driver | When to scale |
|---|---|---|
| Gateway nodes | Concurrent connections | Per-node connection count > 700K |
| Message-service pods | Sends per second | Per-pod CPU > 60% |
| Message-store shards | Storage growth, write rate | Per-shard storage > 60% |
| Gateway registry (Redis) | Unique online users | Memory > 70% |
| Push tier capacity | Push rate | FCM/APNS quota usage |

### 24.2 Cost

At 500M DAU, 25B msg/day:

| Component | $/month |
|---|---|
| Gateway fleet (200 boxes) | ~$80K |
| Message service (compute) | ~$30K |
| Message store (Cassandra/DynamoDB) | ~$200K (2 PB hot) |
| Gateway registry (Redis) | ~$10K |
| Push tier (FCM is free; APNS is free) | $0 |
| Cross-region network egress | ~$50K |
| **Total** | **~$370K/month** |

That's **~$0.00001 per message** — ridiculously cheap compared to
the user-perceived value. SMS at $0.01 per message is 1,000×
more expensive.

## Chapter 25 — Migration story

### 25.1 Going from polling to WebSocket

Phase 1: **Long-poll** existing API. Each client polls every 5s
for new messages.

Phase 2: Add **WebSocket gateway** as an opt-in feature; clients
that support it use it.

Phase 3: **Make WS default**; long-poll remains as fallback for
clients on bad networks.

Phase 4: **Deprecate long-poll** after most clients have updated.

### 25.2 Adding E2E to a non-E2E system

Phase 1: **Key publication infrastructure.** Each device generates
keys; publishes public to the server.

Phase 2: **Signal protocol library** integrated client-side. Send
encrypts; receive decrypts. **Server still sees plaintext if it
wants to** (transitional).

Phase 3: **Server stops storing plaintext.** Persists ciphertext
only. All clients must now support E2E.

Phase 4: **Deprecate server-side search**, **server-side
moderation**, etc. Move what we can to client side; remove what we
can't.

This is **a multi-year migration** at most chat services. WhatsApp
took ~2 years end-to-end-encrypting their existing system.

# Part V — Comparison and Revision

## Chapter 26 — How real chat systems are built

### 26.1 WhatsApp

The public details (Erlang origin, "2M connections per server"
fame):
- **FreeBSD with Erlang** for the connection layer. Erlang's
  lightweight processes are tailor-made for hundreds of thousands
  of long-lived connections.
- **One big multi-tenant cluster** historically; recent years they
  shard more.
- **Signal protocol** for E2E since 2016.
- **GCD-style fan-out** for groups; coalesce events per recipient.

### 26.2 Signal

The reference implementation of E2E messaging:
- **Open-source server**.
- **Signal protocol** (which they invented).
- **Sealed sender** — even the server doesn't know who sent a
  message (just that one was sent).
- **Minimal metadata retention** — strong privacy.

### 26.3 Facebook Messenger

- **MQTT-based protocol** for mobile (more efficient than
  WebSocket on flaky cell networks).
- **"Secret conversations"** are opt-in E2E; default is not E2E
  (server-side moderation, AI features).
- **Multi-modal**: chat, voice, video, payments.

### 26.4 iMessage

- **Per-device routing via APNS** — no separate gateway tier.
- **E2E by default** since launch.
- **Apple owns the OS**, so they can do device-level integration
  that Android can't.

### 26.5 What the patterns reveal

Across all four:

- **Stateless edge + sharded state** is universal.
- **Per-conversation ordering** via a logical clock (seq number).
- **At-least-once + dedup** for delivery.
- **Push fallback** for offline.
- **E2E is increasingly the default**.

## Chapter 27 — Interview cheat sheet

A 45-minute answer:

### Minutes 0–5: clarify
- "1:1 + group; sent/delivered/read; offline delivery; multi-device;
  ordering; presence; E2E."
- "Sub-500ms in-region; 1M msg/sec peak; 100M concurrent
  connections."

### Minutes 5–10: back-of-envelope
- "1M msg/sec; 100M concurrent WS; 2 PB/yr."
- "Gateway is the connection density problem; message service is
  the throughput problem."

### Minutes 10–25: high-level design
- Draw: device → gateway → message service → store.
- Gateways are stateless; registry maps users to gateways.
- Sharded by `conv_id`; clustered by `seq DESC`.
- Push tier for offline.

### Minutes 25–40: deep dives
- **Ordering** via per-conv monotonic seq, assigned by the single
  shard owning that conv.
- **Fan-out**: live to gateways; offline via push.
- **At-least-once + clientMsgId dedup**.
- **E2E via Signal protocol**; server only stores ciphertext.

### Minutes 40–45: wrap up
- 10× scale → more boxes, same shape.
- 100× scale → multi-region with sync.
- Failure: gateway down → clients reconnect; FCM down → next
  foreground reads.
- Out of scope: voice/video, stickers, anti-spam ML.

### What earns "great" vs "good"
- **Naming per-conv `seq` as the ordering authority**.
- **Stateless gateway + Redis registry**.
- **Multi-device sync mechanism** explicitly.
- **Signal protocol** ("double ratchet").
- **The "push fallback" tier** as the offline path.

## Chapter 28 — Revision card

<div class="revision" markdown="1">

**Revision card — Chat System**

**Three numbers**
- 1M msg/sec at peak; 100M concurrent WebSockets per region.
- 25B msg/day; 2 PB/yr of text (media separate).
- ~200 gateway boxes; ~100 message-service pods; sharded
  Cassandra/DynamoDB store.

**LLD (in-process)**
- 4 entities: User, Conversation, Message, DeliveryState.
- **Per-conversation monotonic `seq`** assigned under lock.
- **State pattern** for SENT → DELIVERED → READ.
- Async fan-out via thread pool.

**HLD architecture**
- **Stateless gateway** holds WebSockets; **Redis registry** maps
  user → gateway. Gateways are cattle, not pets.
- **Message service** sharded by `conv_id`; one shard assigns
  `seq` atomically.
- **Message store** (Cassandra/DynamoDB) clustered by
  `(conv_id, seq DESC)`. Latest-N query is cheap.
- **Fan-out worker** finds live gateways via registry; falls back
  to FCM/APNS push for offline.
- **Read-time fan-out** for groups + a per-user unread-count
  projection.

**Delivery semantics**
- At-least-once + `clientMsgId` dedup → effectively-exactly-once.
- Strict per-conversation order via `seq`.
- Multi-device: all devices in registry; fan-out reaches all of
  them.
- Offline: persist on send; push wakes up; client pulls on
  foreground.

**E2E encryption (Signal protocol)**
- Each device has long-term key pair.
- X3DH initial handshake; double ratchet for per-message keys.
- Server stores ciphertext only.
- No server-side search/moderation.

**Failure modes**
- Gateway crash → clients reconnect; 60s TTL on registry.
- Shard failover → 30s write pause; reads from replicas.
- FCM/APNS outage → next app foreground catches up.
- Group with millions of members → online-only fan-out;
  sub-channeling for mega-groups.

**Trade-off summary**
1. Stateless gateway → easy to scale and replace.
2. Shard by `conv_id` → single-shard ordering; hot convs hot.
3. Read-time fan-out → cheap group writes.
4. Push tier → offline catch-up.
5. At-least-once + dedup → no loss, no duplicates.
6. Signal E2E → privacy, no server-side intelligence.

</div>

## Chapter 29 — Elevator pitch

> *"A device opens a long-lived WebSocket to a stateless chat
> gateway; a Redis registry maps the user to their gateway(s).
> Sends go to a message service sharded by `conv_id` — the shard
> assigns a monotonic per-conversation `seq` for ordering and
> persists to Cassandra clustered by (conv_id, seq DESC). A
> fan-out worker pushes the message to recipients' gateways for
> live delivery, or queues an FCM/APNS push for offline. Client
> sends include a `clientMsgId` for at-least-once + dedup. End-
> to-end encryption (Signal protocol) means the server holds only
> ciphertext."*

Recite that and you've covered the design.
