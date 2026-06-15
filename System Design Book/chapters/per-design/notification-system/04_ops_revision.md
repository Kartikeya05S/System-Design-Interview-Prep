# Part IV — Operations

## Chapter 21 — Failure modes in detail

### 21.1 Provider outage (Twilio goes down)

**Detection.** Per-provider error-rate alarm; circuit breaker
trips after N consecutive failures.

**Mitigation:**

1. Router weight drops to 0 for the failed provider.
2. Sticky retry on the next provider; SMS keeps flowing via
   MessageBird/Sinch.
3. Eventually the breaker probes; on success, weight restores.
4. If *all* SMS providers are down (Twilio's status page goes red
   along with the others), the SMS queue backs up; ops paged.

**Worst case.** SMS delivery delayed by minutes. Other channels
unaffected. Documented degraded-mode behavior.

### 21.2 Producer storm

**Scenario.** A bug in a downstream service causes it to call
`POST /v1/notifications` 100,000 times for the same user.

**Detection.** Per-producer rate-limit at the ingest tier
(the rate-limiter design from a previous book applies here).

**Mitigation:**

1. Producer-side rate limit caps the storm to N/sec per producer.
2. Idempotency-key dedup catches any duplicates that get through.
3. Per-user frequency cap in the worker catches anything else.
4. Producer team gets paged with their service name.

### 21.3 Bad template

**Scenario.** Someone pushes a template version with `{{user_name}}`
where the param is actually `userName` (camelCase). Every email
renders as "Hi {{user_name}}".

**Detection.** Notification status shows successful sends, but
support tickets pile up.

**Mitigation:**

1. **Canary deploy.** New templates go out to 1% of audience
   first; observe for an hour before full rollout.
2. **Template versioning.** Each notification stores `template_id`
   AND `template_version`. Rolling back is a config change, not a
   redeploy.
3. **Preview UX** in the template editor. Engineers see what the
   rendered output looks like before push.

## Chapter 22 — Monitoring

### 22.1 Golden signals

| Signal | Threshold |
|---|---|
| Ingest latency p99 | < 100 ms |
| End-to-end p99 (txn lane) | < 5 s |
| End-to-end p99 (bulk lane) | < 60 s |
| Error rate per channel | < 0.5% |
| Per-shard Kafka lag | < 30 s |

### 22.2 Per-channel metrics

| Metric | Why |
|---|---|
| Sends per second per channel | Volume tracking |
| Provider success rate per provider | Choose vendors |
| Bounce rate per channel | Email reputation |
| Per-user delivery count | Spot bots / runaway |
| Frequency-cap hit rate | Are users being over-sent? |

### 22.3 Per-tenant dashboards

Each producer service sees its own:

- Sends per second
- Error rate
- Latency to delivery
- Top users notified

This lets each team self-serve their own debugging.

## Chapter 23 — Capacity planning

### 23.1 What scales with what

| Component | Scales with | Trigger |
|---|---|---|
| Ingest pods | Producer rate | CPU > 60% |
| Kafka brokers | Total partition count | Disk > 60%, network > 60% |
| Channel workers | Per-channel send rate | Consumer lag rising |
| Redis dedup | Send volume | Memory > 70% |
| Status DB | Send volume × retention | Storage > 60% |

### 23.2 Cost

At 25K notifications/sec, 500M/day:

| Component | $/month |
|---|---|
| Ingest pods | ~$3K |
| Kafka cluster (10 brokers) | ~$6K |
| Channel workers | ~$8K |
| Redis (dedup + prefs) | ~$3K |
| Status DB (sharded) | ~$10K |
| SES + SendGrid (email) | ~$50K (volume pricing) |
| Twilio + MessageBird (SMS) | ~$200K (SMS is expensive) |
| FCM + APNS (push) | free |
| **Total** | **~$280K/month** |

SMS dominates. **A real cost-optimization initiative** at this
scale picks SMS providers carefully and uses push wherever
possible.

## Chapter 24 — Migration story

### 24.1 Going from synchronous to async

Phase 1: Deploy ingest API in **shadow mode** — accepts requests,
records but doesn't send.

Phase 2: Dual-send — old direct synchronous path AND new async
path. Compare delivery rates.

Phase 3: Cut over to async; keep direct path as emergency fallback.

Phase 4: Decommission direct path.

### 24.2 Adding a new channel

Concrete steps for, say, "WhatsApp Business":

1. Implement `WhatsAppSender` (new class).
2. Register in `NotificationSenderFactory`.
3. Add `WHATSAPP` to `NotificationChannel` enum.
4. Add `whatsapp.txn` and `whatsapp.bulk` Kafka topics.
5. Deploy `WhatsAppWorker` pool to consume them.
6. Add `whatsapp` to user preference UI.

No service code changes. **That's the Strategy pattern paying
dividends.**

# Part V — Comparison and Revision

## Chapter 25 — How real systems are built

### 25.1 Apple Push Notification Service (APNS)

The system used by every iOS app to deliver push:

- **Persistent connection** from each device to APNS.
- **HTTP/2-based** API for sending notifications.
- **Apple holds the device tokens** — apps don't deal with
  delivery; they just submit notifications.

Our push worker would integrate with APNS exactly as we describe
(provider abstraction; retry; circuit breaker).

### 25.2 Twilio's SendGrid (email)

Public details on their delivery architecture:

- **Sharded by tenant** (each customer gets their own pool of
  sending IPs to protect reputation).
- **Reputation-aware retry** — if an IP is throttled by Gmail,
  switch IPs.
- **Webhook callbacks** for delivery status (bounce, complaint).

Our system integrates with SendGrid via its API; their internal
sharding is invisible to us.

### 25.3 Slack's notification platform

Public talks describe:

- **Per-channel topic** isolation (our chapter 15).
- **Priority lanes** (our chapter 19).
- **Dedup window** of ~24 hours (matches our design).
- **Frequency caps** per user.

These are widely-used patterns; not Slack-specific. Every modern
notification system at scale does these things.

### 25.4 What the patterns reveal

- **Async via queue + worker is universal.**
- **Multiple providers per channel** is universal.
- **At-least-once + dedup** beats trying for exactly-once.
- **Priority lanes** exist everywhere bulk and txn coexist.

## Chapter 26 — Interview cheat sheet

A 45-minute answer:

### Minutes 0–5: clarify

- "Functional: channels (email/SMS/push/in-app), templates,
  retries, preferences, dedup."
- "Non-functional: async, at-least-once + dedup, channel isolation,
  priority lanes."
- "Scale: 25K notif/sec peak; 60% push, 25% email."

### Minutes 5–10: back-of-envelope

- "500M/day. SMS at 5% is the constraint; needs multiple sender
  IDs."
- "22 TB of metadata over 90 days."

### Minutes 10–20: high-level design

- Draw: producer → API → Kafka → channel workers → providers.
- API: `POST /v1/notifications` with `Idempotency-Key`, returns
  202 immediately.
- Topics: `(channel).txn` + `(channel).bulk` for each of 4 channels.

### Minutes 20–35: deep dives

**Channel isolation** — topic per channel + per lane (8 topics);
explain why one queue is unacceptable.

**Dedup** — two layers: producer-side `Idempotency-Key`,
worker-side `(notificationId, channel) → SENT` in Redis with 24h
TTL.

**Multi-provider** — router with weighted load-balancing + circuit
breaker per provider + sticky retry to a *different* provider.

### Minutes 35–45: wrap up

- 10× scale → more partitions; provider rate limits binding.
- Failure modes: Twilio out → reroute; bad template → canary;
  producer storm → ingest rate limit.
- Out of scope: bot classification, billing, two-way messaging.

### What earns "great" vs "good"

- **Naming Idempotency-Key + worker dedup** explicitly.
- **Per-channel-per-lane topics** (8 topics) — not just "one queue".
- **Sticky retry to a different provider** (not the same one).
- **Quiet hours that re-queue, not drop, for bulk.**
- **Pre-rendered campaign uploads** for bulk fan-out.

## Chapter 27 — Revision card

<div class="revision" markdown="1">

**Revision card — Notification System**

**Three numbers**
- 25K notifications/sec peak; 60% push, 25% email, 10% in-app, 5% SMS.
- 22 TB of metadata over 90 days.
- ~$280K/month cost (SMS dominates).

**LLD**
- 5 main classes: `Notification`, `NotificationService`,
  `NotificationSender` (interface), `NotificationSenderFactory`,
  channel-specific senders.
- **Factory + Strategy** for channels.
- **ExecutorService for async** dispatch; method returns PENDING
  immediately.
- **Exponential back-off** retries on transient failures; no
  retry on permanent.
- **Set status to SENT on success** (the original repo missed this).

**HLD**
- **Ingest API** → Kafka (8 topics: 4 channels × 2 lanes) →
  per-topic worker pools → providers.
- **Per-channel isolation** so one provider outage doesn't slow
  others.
- **Per-lane priority** so bulk campaigns don't delay password
  resets.
- **At-least-once + 2-layer dedup** (idempotency key at ingest +
  sent-cache in workers) ≈ effectively-exactly-once.
- **Multiple providers per channel** behind a circuit-breaking
  router with sticky retry to a *different* provider.
- **Preferences checked in worker** (channel pref, quiet hours,
  frequency cap).
- **Bulk fan-out** is a paced job, not a producer-driven storm.

**API contract**
- `POST /v1/notifications` with `Idempotency-Key` → 202 +
  notificationId.
- `GET /v1/notifications/{id}` → current status.

**Failure modes**
- Twilio outage → reroute via circuit breaker; SMS DLQ grows.
- Kafka partition down → producer retries; some delay.
- Worker crash → at-least-once redelivery + dedup.
- Bad template → canary deploy; version + rollback.

**Trade-off summary**
1. Async via Kafka → throughput, isolation, replay.
2. Topic per channel-lane (8 topics) → isolation + priority.
3. At-least-once + dedup → robust + effectively-exactly-once.
4. Multi-provider per channel → resilience.
5. Pre-rendered bulk uploads → paced fan-out.

</div>

## Chapter 28 — Elevator pitch

> *"Producer calls our API, we return 202 immediately, and the
> notification rides Kafka through a topic dedicated to its
> channel and lane. A worker pool per topic consumes, checks
> user preferences, looks up dedup state, and sends via a
> router that picks the best of multiple providers per channel.
> Failures retry on a *different* provider via circuit breaker;
> deduplication at ingest and in the worker turns at-least-once
> into effectively-exactly-once."*

Recite that — the design is covered.
