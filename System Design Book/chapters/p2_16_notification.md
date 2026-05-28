# Notification System

A notification system is the platform glue that delivers a message to a user
through whatever channel they prefer — email, SMS, push, in-app — and survives
the reality that any of those channels can fail at any time. The repo's
in-process service has the right shape (async + retry + factory of channels);
the production version is mostly that shape, scaled out, with the third-party
providers separated by failure domain.

## Step 1 — Scope and back-of-envelope

### Functional requirements

- Send a notification: `(userId, channel, template, params)`.
- Support **multiple channels**: email, SMS, push, in-app.
- **Templates**: subject + body, with per-channel rendering.
- **Retries** with back-off on transient provider failures.
- **User preferences**: opt-out, quiet hours, channel preference.
- **Deduplication**: never send the same logical notification twice.

### Non-functional

- **Async by default.** Producers must not wait on slow providers.
- **At-least-once delivery** with **idempotency** so dedup keeps it ≤ 1.
- **Burst-friendly.** Marketing campaigns send millions in minutes.
- **Per-channel isolation.** SMS being down must not slow email.

### Back-of-envelope

| Quantity | Estimate |
|---|---|
| Daily users notified | 100M |
| Notifications per user per day | 5 (transactional + marketing) |
| Total notifications / day | **500M** → ~5,800/sec average, ~25,000/sec peak |
| Channel mix | 60% push, 25% email, 10% in-app, 5% SMS |
| Payload size | ~1 KB stored, ~4 KB rendered |
| Storage (90 days of history) | 500M × 90 × 1 KB ≈ **45 TB** |

Peak SMS at 5% × 25K ≈ 1,250/sec — but SMS providers cap at 100–300/sec per
sender ID, so we'll need **multiple sender IDs** and per-provider quotas.

## Step 2 — High-level design

<pre class="diagram">
            ┌────────────┐   producers (services that
   client ─▶│   API      │   want to notify a user)
            └─────┬──────┘
                  │   POST /notifications
                  ▼
            ┌────────────┐    enqueue
            │ Ingest tier│ ─────────────▶┌────────────┐
            │ (validate, │                │  Kafka     │  (one topic per channel)
            │  enrich)   │                └────┬───────┘
            └────────────┘                     │
                                               ▼
                                ┌────────────────────────────┐
                                │ Channel workers (per type) │
                                │  Email | SMS | Push | InApp│
                                └────┬───────┬───────┬───────┘
                                     ▼       ▼       ▼
                                  SES/SG  Twilio  FCM/APNS
                                     │       │       │
                                     └─── retries, DLQ, status ───┐
                                                                  ▼
                                                       ┌──────────────────┐
                                                       │ Status / metrics │
                                                       └──────────────────┘
</pre>

### API contract

```text
POST /notifications
  Idempotency-Key: <client-supplied>
  body: {
    userId, type, channelHints?,
    template, params, scheduledFor?, priority?
  }
  202: { notificationId, status: "QUEUED" }

GET /notifications/{id}    → status, attempts, lastError
```

The contract is **fire-and-forget by design**: the API returns immediately
once the notification is in the queue. Whether it ultimately delivered is a
separate `status` query.

### Data model

```text
notifications
  id              PK
  user_id         FK
  channel         enum
  template_id     FK
  params          JSON
  status          enum (QUEUED, SENT, FAILED, BOUNCED)
  attempts        INT
  last_error      TEXT NULL
  idempotency_key VARCHAR
  created_at      TIMESTAMP
  delivered_at    TIMESTAMP NULL
  -- partitioned by created_at (90-day retention)

templates
  id PK, channel, subject_tpl, body_tpl, locale

user_preferences
  user_id PK,
  channel_prefs JSON,         -- {email: true, sms: false, push: true}
  quiet_hours_start, quiet_hours_end, timezone
```

## Step 3 — Deep dive

### 3a — Why a queue per channel

Because **channels fail independently**. If Twilio's SMS API starts throwing
500s, you don't want email and push to slow down behind a shared queue. Per-
channel topics give us per-channel:

- back-pressure (SMS workers slow → SMS topic backlogs, others unaffected),
- scaling (push has 6× the volume → push has 6× the workers),
- isolation (a Twilio outage → SMS DLQ fills, but email keeps flowing).

### 3b — The worker loop

Each channel worker is a stateless consumer. The repo's `NotificationService`
shows the small set of behaviors it must implement:

```java
while (running) {
    Message m = topic.take();              // blocks on empty
    Notification n = decode(m);
    if (alreadyDelivered(n.idempotencyKey)) { ack(); continue; }
    if (!userAllowsThisChannel(n)) { ack(); markSkipped(n); continue; }
    try {
        provider.send(render(n));
        mark(n, SENT);
        ack();
    } catch (TransientException e) {
        if (n.canRetry()) requeue(n, backoff(n.attempts));
        else { ack(); deadLetter(n); }
    }
}
```

Critical details:

- **Idempotency check first.** A consumer crash before ack means we'll see
  this message again. A dedup table (id + 24h TTL) prevents double-send.
- **Preference check second.** Producers don't know about user opt-outs;
  the worker does.
- **Retries with exponential back-off + jitter.** The repo's service uses
  `delay = base * attempt`; a production version uses `base * 2^attempt +
  random(0, base)` to avoid retry storms.
- **DLQ after N attempts.** Don't loop forever; a human looks at the DLQ.

### 3c — Idempotency in detail

There are two layers:

1. **Producer-side idempotency key.** The producer supplies `Idempotency-Key:
   <hash-of-event>`. The ingest tier looks it up in a 24h cache; if present,
   returns the existing notification id without enqueuing. This stops *creating
   the same notification twice* during retries.
2. **Worker-side dedup.** Even with (1), at-least-once delivery on Kafka means
   one notification may be picked up twice. The worker stores
   `(notificationId, channel) -> SENT` in a small KV with TTL; checks before
   sending.

Together these collapse "at-least-once" into "effectively-exactly-once".

### 3d — Templates and personalization

Templates separate **content** (subject, body) from **data** (user's name, the
order's total). Three rules:

- **Render at send time, store params.** Storing the rendered body bloats the
  table and prevents template fixes.
- **Per-channel templates.** A push body is 100 chars; an email body is a
  full HTML message. Same `template_id`, different artifacts.
- **Locale-aware.** Look up the template by `(template_id, user.locale)`.

A small templating engine (Mustache / Handlebars) is plenty. Avoid Turing-
complete templates — they become security holes when content comes from any
third party.

### 3e — User preferences and quiet hours

Three checks happen in the worker, in order:

1. **Channel preference.** User has disabled SMS? Skip and mark `SKIPPED`.
2. **Quiet hours.** Don't deliver between 10pm–7am in the user's timezone.
   Delay delivery (re-enqueue with a future visibility time) instead of
   dropping.
3. **Frequency capping.** "No more than 3 marketing emails per day."
   Maintained as counters in Redis, decremented on send.

These checks belong in the **worker**, not the ingest tier. The producer
shouldn't know about user preferences; the worker is closer to delivery and
has the freshest data.

### 3f — Multiple providers per channel

A single SMS provider is a single point of failure. Production systems run
**N providers in active-active**, fronted by a thin router:

<pre class="diagram">
   SMS worker ──▶ Provider router ──▶ Twilio  (60% weight)
                       │
                       ├──────────▶ MessageBird (30%)
                       └──────────▶ Sinch  (10%, warm spare)
</pre>

The router carries:

- **Weighted routing** by cost/SLA/latency.
- **Circuit breaker per provider** — N failures in a window → pull weight to
  zero for T seconds; let probes through.
- **Sticky retry to a different provider.** First attempt fails on Twilio →
  retry on MessageBird, not on Twilio again.

### 3g — Storage and history

90 days of history at 45 TB is a lot for a row-by-row DB. Two-tier storage:

| Tier | Where | What |
|---|---|---|
| **Hot** | Sharded SQL (partitioned by date) | Last 7 days; fast lookups |
| **Warm** | Object storage + parquet | Days 8–90; scanned for support / debugging |
| **Cold** | Aggregates only | After 90 days, per-user counts/rates |

Hot tier is the only one in the critical path. Warm/cold get queried
infrequently.

### 3h — Burst-mode for campaigns

A marketing send of 10M emails in 10 minutes is **17K/sec** on one channel —
above our average. Two design moves keep this from hurting transactional
notifications:

1. **Priority lanes.** Two Kafka topics per channel: `*.txn` and `*.bulk`.
   Workers consume both with different rates; transactional always wins.
2. **Pre-rendered audience uploads.** Marketing campaigns upload audiences as
   files; a fan-out job paces enqueueing at a configurable rate.

## Step 4 — Wrap up

### Bottleneck at 10× scale

10× → 250K notifications/sec peak. Push (FCM/APNS) tolerates this easily.
SMS becomes the constraint — you need more sender IDs and additional
providers. Email is mostly fine but watch your IP reputation.

### Failure modes

| Failure | Mitigation |
|---|---|
| **Twilio outage** | Circuit break; route to MessageBird; SMS DLQ grows; ops paged |
| **Kafka partition leader down** | Producer retries with back-off; some delay; no loss |
| **Worker crash mid-send** | At-least-once redelivery + idempotency dedup |
| **Bad template** | Template versioning; deploy preview on a small percent first |
| **Runaway producer** | Per-producer rate-limit at the ingest tier; oncall page |
| **Notification storm to one user** | Frequency cap counters + dedup window |

### What's out of scope

- **Two-way messaging** (replies/inbox). A separate domain.
- **Rich in-app inbox UI.** That's a client concern.
- **A/B testing of templates.** A growth-team responsibility.

### Trade-off summary

| Choice | Take | Pay |
|---|---|---|
| Async via Kafka | Throughput; isolation; replay | Eventual consistency on status |
| Per-channel topics | Isolation of provider outages | More topics to manage |
| At-least-once + dedup | Robust delivery | Dedup table is hot data |
| Multiple providers | Resilience, cost arbitrage | Routing logic + per-provider metrics |
| Render at send time | Template fixes are fast | A tiny CPU cost per send |

<div class="revision" markdown="1">

**Revision card — Notification System**

- **Async by default.** Producer → ingest → Kafka (topic per channel) →
  channel workers → providers.
- **At-least-once + worker-side dedup** ≈ effectively-exactly-once.
- **Preferences checked in worker** (channel pref, quiet hours, frequency cap).
- **Multiple providers per channel** behind a circuit-breaking router.
- **Two priority lanes** (`txn`, `bulk`) per channel so campaigns don't block
  password resets.
- **Idempotency-Key from producer**; 24h dedup window in ingest.

</div>
