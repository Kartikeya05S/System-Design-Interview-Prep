<div class="title-page">
<div class="title">Notification System</div>
<div class="subtitle">A Complete System Design — LLD to Production HLD</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

A notification system is the platform glue that delivers a message
to a user through whatever channel they prefer — email, SMS, push,
in-app — and survives the reality that any of those channels can
fail at any time. It's an architecture problem disguised as a feature
request.

This book takes one notification service from the in-process service
in the repo (one Java class with `ExecutorService` retries) to the
production architecture sending half a billion notifications a day
across multiple providers with effectively-exactly-once delivery.

Two ladders, again:

- **The LLD ladder.** A `NotificationSender` abstraction, a Factory
  that picks the right concrete sender, async dispatch via thread
  pool, exponential back-off on retries.
- **The HLD ladder.** A queue topology that isolates channel
  failures, dedup tables that turn at-least-once into
  effectively-exactly-once, a router that load-balances across
  multiple providers per channel with circuit breakers.

The LLD's `NotificationSenderFactory` and `Channel` enum survive the
trip to HLD; the in-process `ExecutorService` becomes a fleet of
Kafka workers; the in-memory dedup map becomes a Redis dedup window.

Alex Xu's four-step framework for the HLD half; the six-step LLD
playbook for the LLD.

# Part I — The Problem

## Chapter 1 — What a notification system actually does

A user receives a notification: "Your package has arrived." It looks
trivial. Behind it is a system that just:

1. Accepted a `notify(user, "package arrived")` call from some other
   service.
2. Looked up the user's channel preferences.
3. Chose which channel to send through (email? SMS? push?).
4. Rendered a template with the user's name and tracking number.
5. Picked one of several SMS providers (Twilio, MessageBird, Sinch).
6. Sent the SMS — and retried with a different provider when the
   first one timed out.
7. Recorded the delivery status for analytics.
8. Did all of this **without blocking** the upstream service.

That's eight discrete responsibilities. The architecture is the
braiding of those responsibilities into a system that survives
provider outages, runaway producers, and the 2 a.m. spam wave.

### Where the notification system lives

```text
   business service ─▶ Notification API ─▶ persisted + queued
                              │
                              ▼
                       channel workers
                       (email, SMS, push, in-app)
                              │
                              ▼
                       third-party providers
                       (SES, SendGrid, Twilio, FCM, APNS, ...)
                              │
                              ▼
                          user device
```

**Reading the diagram.** Four hops between the business event and the
user's device:

1. **Producer service** (any service that wants to notify a user)
   posts a `Notification` request to our API.
2. **API tier** validates, persists, and enqueues — returning
   immediately. The HTTP call is *fire-and-forget* from the
   producer's perspective.
3. **Channel workers** drain channel-specific queues; each is
   isolated so SMS being slow doesn't slow email.
4. **Providers** are the external SaaS layer (SES, Twilio, FCM).
   We may have multiple per channel and route by cost / latency /
   availability.

The user-visible delivery is the last hop. Everything in this book
is about making the first four robust at scale.

### Why this matters

Every interesting product needs to notify its users. The system that
handles those notifications is **shared infrastructure** — built
once, used by every product team. Get it right and every team's
notifications "just work." Get it wrong and every team independently
discovers the same problems: lost messages, double-sends, slow
producers, channel-specific failures.

This is why notification design shows up so often in interviews —
it's a non-trivial backend that *every* engineer at scale will
eventually depend on.

## Chapter 2 — Clarifying requirements (Alex Xu, Step 1)

### Functional requirements

**Must-have**

- **Send** a notification: `(userId, channel, template, params)`.
- **Multiple channels**: email, SMS, push, in-app.
- **Templating**: subject + body with variable interpolation.
- **Retry** on transient failure.
- **Async delivery** — producer doesn't wait for the third-party
  provider.

**Should-have**

- **User preferences**: per-channel opt-out, quiet hours, frequency
  caps.
- **Deduplication**: never deliver the same logical notification
  twice.
- **Delivery status query**: was this notification sent? delivered?
  bounced?
- **Priority lanes**: transactional notifications jump the queue
  ahead of marketing.

**Out of scope**

- Two-way messaging (replies).
- A user-facing inbox UI.
- Anti-spam classification (a separate ML system).
- Rich in-app inbox sync (separate product).

### Non-functional requirements

| Quality | Target |
|---|---|
| **Throughput** | 25,000 notifications/sec peak |
| **Latency from API to delivery** | p99 < 5 sec for transactional; < 60 sec for marketing |
| **Availability** | 99.9% on the ingest tier |
| **Delivery guarantee** | At-least-once + dedup ≈ effectively-exactly-once |
| **Channel isolation** | One channel's outage doesn't slow others |
| **Burst handling** | Marketing send of 10M emails in 10 min absorbed without affecting transactional |

The two dominant qualities:

> *"This is an async, at-least-once-with-dedup system with strict
> channel isolation and priority lanes for transactional notifications."*

Memorize that sentence. It's the design's compass.

### Assumptions worth saying

1. Identity is upstream; we get a `userId`.
2. Templates are managed separately (`templateId` + `params`); we
   don't generate content.
3. Provider integrations exist (we don't write the SMTP client).
4. Channel preferences are read-mostly; cached aggressively.
5. We don't deliver to anonymous users (no `userId`, no notification).

## Chapter 3 — Back-of-envelope estimation

### The first number: notifications per second

```text
DAU                       = 100,000,000
notifications / user / day = 5
total / day               = 500,000,000
avg per second            = 500M / 86,400 ≈ 5,800/sec
peak factor (4×, for marketing campaigns) → 23,000/sec
```

**~25,000/sec peak.** This is the target throughput.

### The second number: channel mix

| Channel | % of traffic | Peak QPS |
|---|---|---|
| Push (FCM/APNS) | 60% | 15,000 |
| Email (SES/SG) | 25% | 6,250 |
| In-app | 10% | 2,500 |
| SMS | 5% | 1,250 |

**SMS at 1,250/sec is the constraint.** Most SMS providers cap at
100–300 SPS per sender ID; we need many sender IDs (or multiple
providers).

### The third number: storage

90 days of notification history:

```text
notification metadata ≈ 500 B (ids, timestamps, status)
per day ≈ 500M × 500 B = 250 GB
90 days ≈ 22 TB hot
```

Plus a "warm" tier for analytics (compressed, columnar) over 1 year:
~30 TB warm.

### The fourth number: dedup memory

A 24-hour dedup window over notifications:

```text
500M dedup keys × ~30 B = 15 GB
```

Fits in a small Redis cluster (3-4 nodes).

### What the numbers tell us

- **Peak throughput is the design driver** — 25K notifications/sec.
- **Channels have wildly different scales** — push is 12× SMS.
  Channel isolation is mandatory.
- **Storage is moderate** — sharded SQL or Cassandra easily handles it.
- **Dedup is cheap** — a small Redis cluster covers everything.

These are the four numbers on the whiteboard before drawing any
architecture.

## Chapter 4 — The one-sentence summary

> *"We're building a 25K-notif/sec async notification platform with
> channel-isolated queues, at-least-once + dedup delivery, multiple
> providers per channel behind a circuit-breaking router, and
> priority lanes so a marketing burst doesn't delay password
> resets."*

That sentence is the design.
