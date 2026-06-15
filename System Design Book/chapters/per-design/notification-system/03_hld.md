# Part III — High-Level Design

The LLD assumed one process with a thread pool. Production assumes
hundreds of pods consuming from Kafka topics, talking to multiple
external providers per channel, with strict per-channel isolation
and effectively-exactly-once delivery.

Alex Xu's four steps.

## Chapter 13 — Step 1 recap

From Part I:
- 25K notifications/sec peak; 60% push, 25% email, 10% in-app, 5% SMS.
- 22 TB of metadata over 90 days.
- 15 GB of dedup state.

Dominant qualities: **async, at-least-once-with-dedup, channel-
isolated, priority-laned**.

## Chapter 14 — Step 2: propose the design

### 14.1 Architecture

<pre class="diagram">
   producer ─▶ ┌────────────────┐
   service     │ Notification   │
               │ Ingest API     │
               │ (validate,     │
               │  dedup,        │
               │  enqueue)      │
               └───────┬────────┘
                       │
                       ▼
               ┌─────────────────────────────────┐
               │ Kafka topics per channel + lane │
               │                                  │
               │  email.txn      sms.txn          │
               │  email.bulk     sms.bulk         │
               │  push.txn       inapp.txn        │
               │  push.bulk      inapp.bulk       │
               └────────────────┬────────────────┘
                                 │
              ┌──────────────────┼──────────────────┐
              ▼                  ▼                  ▼
       ┌─────────────┐   ┌─────────────┐   ┌─────────────┐
       │ Email worker│   │ SMS worker  │   │ Push worker │
       │ (preference │   │ + provider  │   │ + FCM/APNS  │
       │  check +    │   │ router)     │   │ tokens)     │
       │  dedup)     │   │             │   │             │
       └──────┬──────┘   └──────┬──────┘   └──────┬──────┘
              │                  │                  │
              ▼                  ▼                  ▼
       ┌─────────────┐   ┌─────────────┐   ┌─────────────┐
       │ SES /       │   │ Twilio /    │   │ FCM / APNS  │
       │ SendGrid    │   │ MessageBird │   │             │
       │ (multiple)  │   │ (multiple)  │   │             │
       └─────────────┘   └─────────────┘   └─────────────┘
                                  │
                                  ▼
                       ┌────────────────────┐
                       │ Status DB          │
                       │ + delivery events  │
                       └────────────────────┘
</pre>

**Reading the diagram, top to bottom.** Five layers:

1. **Ingest API.** Stateless HTTP endpoint that validates, performs
   producer-side dedup, persists the notification, and pushes onto
   the right Kafka topic. Returns 202 with the notification ID.
2. **Kafka topics.** One per `(channel, lane)` — so 8 topics for
   4 channels × 2 lanes (transactional + bulk). This is the
   isolation boundary. If Twilio is slow, only `sms.*` topics back
   up; everything else flows.
3. **Channel workers.** Stateless consumer pods. One worker pool
   per topic. Each worker reads from its topic, checks user
   preferences and dedup, calls the right provider via a router.
4. **Providers.** External SaaS — SES, SendGrid, Twilio, FCM, APNS.
   Multiple per channel for resilience.
5. **Status DB.** Records every notification's lifecycle. Read by
   the `getStatus` API and by analytics.

### 14.2 API contract

```text
POST /v1/notifications
  Idempotency-Key: <client-supplied>
  body: {
    userId,
    type,                            (template id)
    channelHints?,                  ["push","email"] — preference order
    params,                         (template variables)
    scheduledFor?,                 (epoch ms; null = now)
    priority?                       ("txn" | "bulk", default "txn")
  }
  → 202 Accepted
  { notificationId, status: "QUEUED" }

GET /v1/notifications/{id}
  → 200 OK
  { id, status, attempts, lastError?, sentAt?, channel, recipient }

GET /v1/users/{userId}/notifications?status=SENT&limit=50
  (paginated history)
```

**Idempotency-Key** is critical. Producers retry on network errors.
Without the key, a retry creates a *new* notification — the user
gets duplicate messages.

### 14.3 Data model

```text
notifications
  notification_id  UUID PK
  user_id          BIGINT
  channel          enum (EMAIL, SMS, PUSH, IN_APP)
  lane             enum (TXN, BULK)
  template_id      VARCHAR
  params           JSONB
  status           enum (QUEUED, SENT, FAILED, BOUNCED, SKIPPED)
  attempts         INT
  last_error       TEXT
  idempotency_key  TEXT NULL
  created_at, sent_at, delivered_at
  -- partitioned by created_at, 90-day retention
  -- index on (user_id, created_at DESC) for user history
  -- index on idempotency_key for dedup lookups

templates
  template_id PK, channel, subject_tpl, body_tpl, locale

user_preferences
  user_id PK,
  channel_prefs JSONB,        {email: true, sms: false, push: true}
  quiet_hours_start, quiet_hours_end, timezone

dedup_cache         (in Redis, 24h TTL)
  key:  dedup:{notification_hash}
  val:  notification_id (the one we already accepted)
```

Hash for dedup: `SHA(userId, channel, templateId, params)`. If two
producers send the same logical notification, the second is
deduped at ingest.

## Chapter 15 — Step 3: Deep dive — channel isolation

The single most important architectural decision: **why a topic per
channel-and-lane?**

### 15.1 The problem with a single queue

```text
single queue ─▶ workers ─▶ all providers
```

If Twilio (SMS) starts returning 5xxs, SMS sends queue up; if our
workers are channel-agnostic, they all get stuck retrying SMS;
email and push deliveries slow down. **One channel's failure
takes the whole system down.**

### 15.2 The fix: topic per channel

```text
email queue   ─▶ email workers   ─▶ SES/SendGrid
sms queue     ─▶ sms workers     ─▶ Twilio/MessageBird
push queue    ─▶ push workers    ─▶ FCM/APNS
inapp queue   ─▶ inapp workers   ─▶ (internal)
```

When Twilio dies:
- SMS workers retry, fail, eventually DLQ.
- SMS queue backs up.
- Email/push/in-app flow unaffected.

**This is the production answer.** Every modern notification system
does this.

### 15.3 The fix gets better: per-channel **lanes**

A marketing campaign of 10M emails — that's 17K/sec for 10 minutes.
If it shares the email queue with password reset emails, the
password reset waits 10 minutes behind 10M marketing emails. Users
notice.

```text
email.txn  ─▶ workers for txn   (small lane, fast)
email.bulk ─▶ workers for bulk  (large lane, paced)
```

Per-channel-per-lane queues. **8 topics for 4 channels × 2 lanes.**

- **Transactional workers**: small in count but fast; always-on.
- **Bulk workers**: many in count but rate-limited (no provider
  rate-limit exceeded); slower.

Result: transactional notifications fly through; bulk notifications
take their time. Both happen.

## Chapter 16 — Step 3: Deep dive — at-least-once + dedup

Kafka gives **at-least-once** by default. A worker can crash after
sending but before committing the offset; on restart, it sees the
same message and sends again. **The user gets the notification
twice.**

### 16.1 Two layers of dedup

**Layer 1: Producer-side, at ingest.** The producer supplies an
`Idempotency-Key`. The ingest API checks a Redis dedup cache: if
the key exists, return the existing `notificationId` without
enqueuing. **24-hour TTL.**

**Layer 2: Worker-side, before send.** Even after layer 1, a worker
might re-process the same notification (retry from Kafka). Before
each send, the worker checks a dedup table:
`(notificationId, channel) → SENT`. If present, skip and ack.

```python
def process(notification):
    key = f"sent:{notification.id}:{notification.channel}"
    if redis.exists(key):
        commit_offset(); return                          # already sent

    provider.send(notification)
    redis.setex(key, 24*3600, "1")
    update_status(notification.id, SENT)
    commit_offset()
```

The redis `SETEX` happens **before** committing the offset. If the
worker crashes between `setex` and offset-commit, the next worker
sees the dedup key and skips — correct.

Together, the two layers turn at-least-once delivery into
**effectively-exactly-once** in practice.

### 16.2 Why not exactly-once?

True exactly-once across our system + external providers is
impossible (Twilio doesn't speak our dedup protocol). At-least-once
+ dedup is the best we can do.

The Kafka transactional producer (chapter on stream processing)
gives exactly-once *between* Kafka topics, but our send is an
external HTTP call to Twilio — outside Kafka's transaction
boundary.

## Chapter 17 — Step 3: Deep dive — multi-provider routing

A single SMS provider (Twilio) is a single point of failure. The
fix: run multiple providers in active-active.

### 17.1 The router

```text
SMS worker ─▶ Provider router ─▶ Twilio       (60% weight)
                  │
                  ├─────────────▶ MessageBird  (30%)
                  └─────────────▶ Sinch        (10% — warm spare)
```

Three behaviors:

1. **Weighted load-balancing.** Default routing by configured
   weights (cost, SLA, latency tradeoffs).
2. **Circuit breaker per provider.** N consecutive failures → pull
   weight to 0 for T seconds; let probes through; re-open.
3. **Sticky retry on different provider.** First attempt fails on
   Twilio → retry on MessageBird, *not* on Twilio again. (This
   is the part people get wrong — naive retry-with-back-off would
   send three failed attempts to the same broken provider.)

### 17.2 Provider abstraction

```java
public interface NotificationProvider {
    void send(Notification n) throws ProviderException;
    String name();
    double currentWeight();   // dynamically adjusted by circuit breaker
}
```

Each provider implementation wraps its SDK / HTTP calls. The router
holds a list of providers per channel, plus circuit-breaker state.

### 17.3 The route decision

```python
def route(notification, retry_count):
    providers = list_providers_for(notification.channel)
    if retry_count > 0:
        # don't retry on the provider that just failed
        providers = [p for p in providers if p != last_provider(notification)]
    return weighted_choose(providers)
```

For known-flaky providers, the circuit breaker pre-emptively
removes them. For one-off failures, we just route around the
failing call.

## Chapter 18 — Step 3: Deep dive — user preferences and quiet hours

User preferences are read on **every** send (millions of times per
day). They must be fast and consistent.

### 18.1 The preference check

```python
def send_to_user(notification):
    prefs = preference_cache.get(notification.user_id)
    if prefs is None:
        prefs = preference_db.read(notification.user_id)
        preference_cache.set(notification.user_id, prefs, ttl=300)

    if not prefs.channel_enabled(notification.channel):
        notification.status = SKIPPED
        return

    if prefs.in_quiet_hours(now_in_user_tz(prefs)):
        if notification.lane == BULK:
            re_enqueue_for_after_quiet(notification, prefs)
            return
        # transactional pushes through even during quiet hours

    if exceeds_frequency_cap(notification.user_id, notification.type):
        notification.status = SKIPPED
        return

    send(notification)
```

Three checks, in order:

1. **Channel preference.** User disabled SMS? Skip.
2. **Quiet hours.** Don't deliver between 10pm and 7am in user
   timezone — except transactional notifications, which override.
3. **Frequency capping.** "No more than 3 marketing emails per day"
   — counters in Redis, decremented per send.

### 18.2 The cache

`user_preferences` is read-mostly. Cache in Redis with 5-minute TTL;
invalidate on user update. Hit rate > 99%.

## Chapter 19 — Step 3: Deep dive — burst handling

A marketing campaign sends 10M emails in 10 minutes — 17K/sec on
the email channel alone. This must not delay transactional sends.

### 19.1 Pre-rendered audience uploads

Marketing campaigns aren't sent via the API one-at-a-time. They
upload:

```text
campaigns
  campaign_id, template_id, params_csv (per-user variables)

audience
  campaign_id, user_id  (millions of rows)
```

A **fan-out job** reads the audience and writes one notification
per user to the `*.bulk` topic at a **paced** rate — say 5K/sec.
The 10M campaign takes ~30 minutes; transactional notifications
fly through unaffected.

### 19.2 Backpressure on bulk

The bulk lane workers are rate-limited per provider (so we don't
trigger provider rate limits). If providers are slow, bulk slows
down; the campaign queue grows; the system stays stable.

### 19.3 Why transactional gets priority

Two reasons:

1. **User experience.** A password reset email at the bottom of a
   10M campaign queue is a customer-service ticket.
2. **Per-provider rate limits.** Some providers throttle bulk
   senders more aggressively than transactional senders. Lane
   separation lets us configure differently.

## Chapter 20 — Step 4: Wrap up

### 20.1 At 10× scale

10× = 250K notifications/sec peak. Per-channel topics grow to many
partitions; consumer groups scale out. Per-provider rate limits
become the binding constraint, not our infrastructure.

### 20.2 At 100× scale

Push (FCM/APNS) at 2.5M/sec is fine. Email at ~1M/sec needs
careful provider relationships. SMS at 250K/sec is a **business
problem** (provider costs become enormous; need negotiated
contracts).

The architecture's shape doesn't change. The numbers do.

### 20.3 Failure modes

| Failure | Mitigation |
|---|---|
| Twilio outage | Circuit breaker; route to MessageBird; SMS DLQ grows; ops paged |
| Kafka partition leader down | Producer retries with back-off; some delay; no loss |
| Worker crash mid-send | At-least-once redelivery + dedup |
| Bad template | Template versioning; canary on small audience first |
| Runaway producer | Per-producer rate-limit at ingest; oncall paged |
| Storm of notifications to one user | Frequency cap + dedup window |
| Status DB lag | `getStatus` returns slightly stale data; eventually consistent |

### 20.4 Trade-off summary

| Choice | Take | Pay |
|---|---|---|
| Async via Kafka | Throughput; isolation; replay | Eventual consistency on status |
| Topic per channel + lane | Channel/priority isolation | More topics to operate (8 vs 1) |
| At-least-once + dedup | No loss, effectively-exactly-once | Dedup table is hot data |
| Multi-provider per channel | Resilience, cost arbitrage | Router + circuit-breaker per provider |
| Preference check in worker | Always uses fresh prefs | Worker has more code |
| Pre-rendered audience for bulk | Paced fan-out doesn't shock the system | One more orchestration job |
