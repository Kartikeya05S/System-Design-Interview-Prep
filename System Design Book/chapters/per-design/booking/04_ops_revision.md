# Part IV — Operations

## Chapter 19 — Failure modes in detail

### 19.1 Per-show shard failover

**Scenario.** The Redis shard holding a popular show's seat state
fails over to a replica. ~30 seconds of write outage.

**Detection.** Health check fails on primary.

**Mitigation:**
1. **Replica is promoted** in 30s.
2. **In-flight lock attempts fail** — users see "couldn't reserve;
   please try again."
3. **Browse path unaffected** (different cache).

**Worst case.** 30s of failed locks on shows in that shard.
Acceptable; users retry.

### 19.2 Webhook lost

**Scenario.** Payment provider sends a webhook; it's lost (network
glitch, our endpoint timeout). The booking is forever PENDING.

**Detection.** Per-booking PENDING-too-long metric.

**Mitigation:**
1. **Reconciliation job** runs hourly: for each PENDING booking
   past hold expiry, query the payment provider for status.
2. If payment succeeded → confirm.
3. If payment failed/expired → release.
4. **Operations playbook** for stuck cases.

The webhook is fast-path; reconciliation is safety net.

### 19.3 Flash-sale queue backlog

**Scenario.** A surprise viral show: queue grows to 100K
participants. Admission rate is 100/sec; ETAs are 15 minutes.

**Detection.** Queue length spikes.

**Mitigation:**
1. **Increase admission rate** as long as Redis shard tolerates.
2. **Communicate honestly** — show a banner with ETA.
3. **Alert ops** so they can prepare more capacity.

### 19.4 Refund stuck

**Scenario.** Hold expired between payment and confirm; we initiated
refund; refund failed at payment provider.

**Mitigation:**
1. **Mark booking REFUND_PENDING**.
2. **Retry queue** drains refund requests.
3. **Manual review** for stuck refunds after N retries.
4. **Customer support** notified to reach out proactively.

## Chapter 20 — Monitoring

### 20.1 Golden signals

| Signal | Threshold |
|---|---|
| Hold p99 latency | < 500 ms |
| Confirm p99 latency | < 1 sec |
| Browse p99 latency | < 100 ms |
| Lock failure rate | < 5% (excluding "sold out") |
| Webhook latency p99 | < 2 sec |
| Pending booking age (max) | < 1 hour |
| Refund success rate | > 99% |

### 20.2 Per-show metrics

| Metric | Why |
|---|---|
| Lock attempts/sec per show | Detect flash sales |
| Lock contention rate | High = hot show, may need queue |
| Hold expiry rate | If high, holds are too short or payment too slow |
| Booking conversion rate | UX quality |
| Queue position distribution | Capacity planning |

## Chapter 21 — Capacity planning

### 21.1 Scale drivers

| Component | Driver | When to scale |
|---|---|---|
| Booking API pods | Hold + confirm QPS | CPU > 60% |
| Redis cluster | Per-shard ops/sec | Shard CPU > 60% |
| Booking DB | Bookings per day × retention | Storage > 60% |
| Queue workers | Hot shows in flight | Backlog rising |
| Payment provider quota | Tickets/day | Watch contract usage |

### 21.2 Cost

At 5M tickets/day, 10K peak lock req/sec:

| Component | $/month |
|---|---|
| Redis cluster (10 shards × 3 replicas) | ~$30K |
| Booking DB (sharded SQL) | ~$50K |
| Booking API pods | ~$15K |
| Queue workers | ~$5K |
| CDN | ~$15K |
| Payment processing fees | ~$variable |
| **Total** | **~$115K/month** |

Per-ticket infrastructure cost: **~$0.0008**. Vastly cheaper than
the payment processing fee (typically 2-3% of ticket price).

# Part V — Comparison and Revision

## Chapter 22 — How real systems are built

### 22.1 BookMyShow (India)

- **Redis-based seat state** with atomic operations (similar to
  our design).
- **Queue system for hot shows** (visible to users — "you're in
  line").
- **Multi-region** with city-based clustering.

### 22.2 Ticketmaster

- **Verified Fan** queue system for high-demand events (Taylor
  Swift, BTS).
- **Pre-sale codes** for fans; the open sale is a true scramble.
- **Bot detection** integrated with the queue.

### 22.3 Fandango

- US-focused; smaller scale.
- **Standard seat-lock model**.
- **Integration with theater chains** (Regal, AMC) — they have
  their own backends; Fandango federates.

### 22.4 What the patterns reveal

- **Seat-state in Redis with atomic ops** is universal.
- **Queue for hot shows** is universal.
- **Webhook-driven payment confirmation** is universal.
- **Per-show sharding** is the default.

## Chapter 23 — Interview cheat sheet

A 45-minute answer:

### Minutes 0–5: clarify
- "Browse, hold, pay, confirm. No double-booking. Flash sales."
- "Read-mostly browse; CP on book."
- "Scale: 100K browse QPS; 10K hold QPS during flash sales."

### Minutes 5–10: back-of-envelope
- "Read:write heavily lopsided."
- "Seat state in Redis; bookings sharded by show_id."

### Minutes 10–25: high-level design
- Draw: CDN → browse (eventual).
- Draw: queue (for hot shows) → booking API → Redis Lua → DB →
  payment → webhook.
- Lua script for atomic multi-seat lock.

### Minutes 25–40: deep dives
- **Atomic multi-seat lock via Lua** — check all, lock all.
- **Webhook as source of truth** for payment.
- **Flash-sale queue** for crowd control.
- **Auto-expiring holds + sweeper.**

### Minutes 40–45: wrap up
- 10× scale → more shards.
- 100× scale → dozens of concurrent flash sales.
- Failures: Redis down → replica; webhook lost → reconciliation;
  hold expired during payment → auto-refund.
- Out of scope: theater ops, loyalty.

### What earns "great" vs "good"
- **Per-show shard with Lua script** for atomic lock.
- **Webhook as source of truth** (not browser-driven confirm).
- **Idempotency-Key** on holds.
- **Flash-sale queue** for hot shows.
- **Auto-refund** for hold-expired-at-confirm race.

## Chapter 24 — Revision card

<div class="revision" markdown="1">

**Revision card — Movie Ticket Booking**

**Three numbers**
- 100K browse QPS; 10K hold/book QPS during flash sales.
- 5-minute hold duration; 1.8 TB/yr bookings.
- 50K concurrent users in flash-sale opens.

**LLD**
- 6 entities + SeatLockService.
- **State pattern** on seats: AVAILABLE → HELD → BOOKED with
  timed expiry.
- `synchronized lockSeats` for atomic multi-seat lock.
- **Check-then-lock** structure for all-or-nothing semantics.

**HLD architecture**
- **Per-show Redis shard** holds seat state in a hash.
- **Lua script** does atomic multi-seat check-then-lock.
- **Per-show sharded booking DB** for locality.
- **Webhook-driven payment** confirmation, with idempotent
  handler.
- **Flash-sale queue** (Redis ZSET) for hot shows; paced
  admission.
- **CDN + read replicas** for the eventual-consistency browse
  path.
- **Reconciliation job** for stuck PENDING bookings.
- **Auto-refund** when hold expires between payment and confirm.

**Failure modes**
- Redis shard down → replica; brief outage.
- Webhook lost → reconciliation catches it.
- Hold expires post-payment → auto-refund.
- Surprise viral show → auto-scale + queue.

**Trade-off summary**
1. Per-show Redis shard → atomic lock locality.
2. Lua check-then-lock → all-or-nothing semantics.
3. Webhook = truth → robust to browser failures.
4. Idempotency-Key → safe retries.
5. Flash-sale queue → bounded contention.
6. Browse caching → massive read absorption.

</div>

## Chapter 25 — Elevator pitch

> *"Browse path is read-mostly: CDN absorbs most traffic; origin
> serves from cached show metadata. Book path is strict: a Lua
> script on the per-show Redis shard atomically checks all
> requested seats are available, then locks them all under a
> 5-minute timed hold. The user is redirected to the payment
> provider; their webhook is the source of truth for confirming
> the booking. Locks auto-expire if payment doesn't complete;
> a reconciliation job catches lost webhooks. For hot shows
> (concerts, releases), a queue paces 50K simultaneous buyers
> down to a manageable 100/sec admission rate."*

Recite that — the design is covered.
