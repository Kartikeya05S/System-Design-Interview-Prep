# Chat System (WhatsApp / Messenger)

A chat system is the single most-asked "design X" interview at consumer-
product companies. Despite its surface simplicity, it's the canonical
**stateful, real-time, multi-device** problem — and it has at least three
features (presence, group fan-out, exactly-once delivery) that interact in
non-obvious ways. This chapter walks the production shape end-to-end.

## Step 1 — Scope and back-of-envelope

### Functional requirements

- **1:1 messaging** — Alice sends a message to Bob; Bob receives it.
- **Group chats** — N members; everyone gets every message.
- **Delivery state** — Sent / Delivered / Read (the blue-tick ladder).
- **Multiple devices** per user — phone, tablet, laptop — all in sync.
- **Presence** — show "online" / "last seen" / "typing".
- **Offline delivery** — receive messages sent while offline.

### Non-functional

- **Low latency** — p99 < 500 ms end-to-end.
- **At-least-once delivery** + idempotent dedup → no losses, no duplicates.
- **Strict ordering** within a conversation (per-pair / per-group).
- **Highly available** — chat being down is a top-tier outage.
- **Eventually consistent** for the "is Bob online" indicator; **strong**
  for "did this message persist".

### Back-of-envelope

| Quantity | Estimate |
|---|---|
| Users | 1B; ~500M DAU |
| Messages / user / day | 50 |
| Total messages / day | **25B** → ~290K /sec average, ~1M /sec peak |
| Avg message size | 200 B; some media |
| Total storage / day | ~5 TB text; media handled separately |
| Concurrent connections | ~100M peak (long-lived WebSockets) |

The interesting numbers: **100M long-lived connections** and **1M
msgs/sec peak**. Those dictate the design.

## Step 2 — High-level design

<pre class="diagram">
                                    ┌──────────────────────┐
   device ─── WebSocket ─────────▶ │ Chat gateway         │  (stateless,
                                    │ (LB + WS termination)│   autoscaled)
                                    └────────┬─────────────┘
                                              │
                          ┌───────────────────┴────────────────────┐
                          ▼                                        ▼
                ┌──────────────────┐                    ┌──────────────────┐
                │ Message service  │                    │ Presence service │
                │ (sharded by      │                    │ (Redis: user →   │
                │ conversation_id) │                    │ active gateways) │
                └────────┬─────────┘                    └──────────────────┘
                          │ persist + queue
                          ▼
                ┌──────────────────┐    fan-out    ┌──────────────────────┐
                │ Message store    │              │ Delivery worker      │
                │ (Cassandra)      │ ───────────▶ │ (push to recipients) │
                └──────────────────┘              └──────────────────────┘
                                                                 │ offline?
                                                                 ▼
                                                       FCM / APNS push
</pre>

### API contract

```text
WebSocket frames (over a persistent connection)

  → SEND { conversationId, clientMsgId, payload, ts }
  ← ACK  { clientMsgId, serverMsgId, seq }            (server persisted it)
  ← MSG  { conversationId, serverMsgId, seq, from, payload, ts }   (incoming)
  → READ { conversationId, upToSeq }                  (mark messages read)
  ← STATE { messageId, state: SENT|DELIVERED|READ }

REST (auxiliary)

  POST  /conversations               create a group / 1:1
  GET   /conversations/{id}/messages?before=seq    (history pagination)
  PUT   /devices/{id}/typing         typing indicator
```

### Data model

```text
conversations
  conv_id PK, type (1:1 | group), title?, member_count
  sharded by conv_id

conversation_members
  conv_id, user_id, role, joined_at, last_read_seq
  PK (conv_id, user_id); sharded by conv_id

messages
  conv_id, seq BIGINT, server_msg_id, from_user, body, sent_at
  PK (conv_id, seq)
  partitioned by conv_id; **clustered by seq DESC**     (recent first)

delivery_state                       (small KV)
  conv_id, msg_id, user_id, state (SENT|DELIVERED|READ), updated_at
```

Why sort by `seq DESC` clustered: the dominant query is "give me the
latest N messages in this conversation," which is a cheap scan from the
top of one partition.

## Step 3 — Deep dive

### 3a — The WebSocket gateway: a million connections per machine

The chat gateway holds **persistent connections**. A modern server (with
the right tuning — file-descriptor limits, epoll/kqueue, small per-
connection state) handles 500K–1M connections. To reach 100M connections:

- **~100–200 gateway nodes**.
- A **gateway registry** in Redis maps `userId → [gateway nodes where they
  have active connections]` (multiple devices on different nodes is normal).
- When the message service needs to push to user U, it consults the
  registry and forwards to those nodes.

A gateway has no business logic — its only jobs are:
- Authenticate the connection on open.
- Forward outgoing client frames to the message service.
- Push incoming frames from the delivery worker to the client.

That statelessness is what lets a gateway crash without losing messages:
clients reconnect; the new gateway updates the registry; delivery resumes.

### 3b — Message ordering: per-conversation `seq`

Two users in the same group both send at the same millisecond. Whose
message comes first?

The message service assigns a **monotonic per-conversation `seq`** at
persist time. Implementation: `INSERT ... RETURNING seq` (in SQL) or a
**single-writer-per-partition** model in the message store. All readers
order by `seq`, not by client timestamps (clocks lie).

Because each conversation lives on **one shard**, sequencing is local — no
distributed coordination needed.

### 3c — Group fan-out: write-time vs read-time

For 1:1 chat it's trivial. For groups, two patterns:

| Pattern | How | Trade-off |
|---|---|---|
| **Write-time fan-out** | At send, write one row per (recipient, message) into a per-user inbox | Reads are cheap (read your own inbox); writes amplify by N |
| **Read-time fan-out** | Store one row per message in a shared per-conversation log; readers query it | Cheap writes; reads scan a shared log |

Real systems use **read-time for normal groups + write-time for the
"unread count" projection**. Reading the conversation: scan the
conv partition. Showing "you have 3 unread chats" on app open: read a per-
user index updated on write.

For a Reddit-style "thread you joined" with thousands of new comments,
this becomes the same news-feed question — see the next chapter.

### 3d — Delivery state (the blue ticks)

Three events per message per recipient:

- **SENT**: server persisted it (sender's blue check #1).
- **DELIVERED**: it reached the recipient's device (sender's blue check
  #2).
- **READ**: the recipient's app showed it (the read receipt).

Each is a state-machine update on `(message, recipient)`. Stored in a
small KV (Redis or a key-value store like DynamoDB) keyed by
`(conv_id, msg_id, user_id) -> state`. Updates fire over WebSocket as
`STATE` frames.

For groups, **batch the read-receipt updates** ("read up to seq X") so we
don't write one row per (user × message). A `READ` frame says "I've read
up through `seq=42`" — one DB update, not 42.

### 3e — Multi-device sync

A user opens chat on phone *and* laptop *and* tablet. The flow:

1. Each device opens its own WebSocket, registers in the gateway
   registry under the same `userId`.
2. New messages fan out to **all of the user's devices** in the registry.
3. Read receipts from any device update the conversation's `last_read_seq`
   for the user → that update propagates back to all devices, hiding the
   unread badge.

For **historical sync** (a new device wants the last 30 days): standard
pagination — `GET /messages?before=seq&limit=50` — until the device has
what it wants. Light clients (mobile) typically only sync the latest N
chats; heavy clients (desktop) sync more.

### 3f — Presence: the cheap-but-tricky problem

"Last seen 2 minutes ago" looks easy until you realize you're writing on
**every connection event for 100M users**.

The minimal correct design:

- **Each gateway pings Redis** every `T` seconds with the set of users
  it has online: `SADD online_users user_id` with an expiry.
- "Is X online?" = `EXISTS online_users:user_id` — single Redis op.
- "Last seen" is stored less often: every minute of activity, batch-write
  `(user_id, last_active_at)` to a small KV.

Presence is **eventually consistent**. A 30-second lag on "Bob just went
offline" is invisible to humans.

### 3g — Offline delivery

If a recipient is offline, the message goes to **a durable queue per
user**: `inbox:{user_id}`. On reconnect, the device requests
`/messages?since=last_seq` and the server replays from the message store
(not from the inbox — the store is durable, the queue may have expired).

For push **notifications** (FCM / APNS) the message service triggers a
push event when the recipient isn't reachable through any gateway. The
push payload contains a hint, not the message body (privacy + length
limits). The device fetches the message body on tap.

### 3h — End-to-end encryption (briefly)

Modern chat is E2E-encrypted (Signal Protocol). The server **never sees
plaintext**. This complicates everything we just designed:

- **Search** isn't server-side; clients index locally.
- **Server can't moderate content**; relies on user reports.
- **Backup** is encrypted with a client-derived key.
- **Sequencing and ordering** still work (the server orders ciphertext).
- **Push notifications** carry only "Alice sent you a message," not the
  body.

The Signal Protocol's **double-ratchet** algorithm gives forward secrecy
per message — getting one private key doesn't unlock the history. The
interview win is naming this and saying you'd offload key management to
the proven library, not roll your own crypto.

## Step 4 — Wrap up

### Bottleneck at 10× scale

10× → 10M msgs/sec, 1B connections. The chokepoints are **gateway
connection density** (need an order of magnitude more nodes) and
**per-conversation write hotspots** (a group chat with 1000 members
posting concurrently). Mitigations:

- **Edge proxies** with WebSocket termination on every continent.
- **Conversation sub-sharding** for very large groups (split into
  sub-channels; reconcile on read).

### Failure modes

| Failure | Mitigation |
|---|---|
| Gateway crash | Clients reconnect to a different gateway; registry self-heals |
| Message-store partition down | Affected conversations pause; others unaffected (sharded by conv_id) |
| Push provider (FCM/APNS) outage | Messages queue; users see them on next foreground |
| Duplicate sends (retried by client) | `clientMsgId` dedup on the message service |
| Replay attacks / dropped offline messages | Client re-syncs by `since=last_seq` |

### What's out of scope

- **Voice/video calling** — different transport (WebRTC / SFU).
- **Stickers, GIFs, file attachments** — separate media pipeline; chat
  carries only a URL.
- **Anti-spam, anti-abuse** — typically a separate reactive system.

### Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Stateless WebSocket gateway | Crash-safe; trivially scales | Registry needed to find users |
| Per-conv seq + clustered store | Trivial ordering; cheap pagination | Hot conversations = hot partitions |
| Read-time fan-out + unread index | Cheap writes, fast group reads | Two storage paths to keep in sync |
| At-least-once + clientMsgId dedup | No loss, no dup | Dedup window storage |
| E2E encryption (Signal protocol) | True privacy | No server-side moderation/search |

<div class="revision" markdown="1">

**Revision card — Chat System**

- **WebSocket gateways** (100–200 nodes) hold the long-lived connections;
  **stateless** so they can be killed/restarted. A **Redis registry**
  maps `userId → gateways`.
- **Message store sharded by `conv_id`**; per-conv monotonic `seq` is the
  ordering. Cassandra-style clustered table sorted by `seq DESC`.
- **Read-time fan-out** for groups + a separate **unread-count
  projection** for the home screen.
- **`clientMsgId` dedup** = at-least-once + idempotent → effectively-once.
- **Presence** = Redis set with TTL; eventually consistent is fine.
- **Offline** = sender writes to durable store; recipient re-syncs by
  `since=last_seq`; **FCM/APNS** triggers a wake-up notification.
- **E2E encryption** = Signal Protocol library; server never sees plaintext.

</div>
