# Movie Ticket Booking

The repo's BookMyShow design solves the heart of this problem at the LLD
level: `SeatLockService` uses synchronized locks with timed expiry so two
users can't buy the same seat. Scaled up, the question becomes: how do you do
that across a fleet, under a flash sale, when 50,000 fans hit "buy" the
millisecond a popular concert opens? This chapter walks the path from the
single-process lock to a distributed, money-correct seat reservation system.

## Step 1 — Scope and back-of-envelope

### Functional requirements

- Browse movies, theaters, shows, and **seat maps**.
- **Hold** specific seats for a few minutes while the user pays.
- **Pay** to confirm; **release** the hold (manually or by expiry).
- **Seat layouts** vary per screen; some seats are premium, accessible, etc.
- **No double-booking**, ever — even under massive concurrent contention.

### Non-functional

- **Strong consistency on seat ownership.** This is a CP system in the CAP
  sense; we'll refuse service before we sell the same seat twice.
- **Low p99 on browse paths.** Showtimes and seat maps must be fast.
- **Bursty.** A popular release: 100K simultaneous users in the first minute.
- **Auditable.** Money trail must reconcile.

### Back-of-envelope

| Quantity | Estimate |
|---|---|
| Theaters | 50K |
| Shows per day | 500K |
| Seats per show (avg) | 150 |
| Tickets sold / day | 5M |
| Browse QPS (avg) | 200K — cacheable |
| Browse QPS (peak release) | 2M+ |
| Hold/book QPS (peak) | 50K /sec for ~60 seconds |
| Storage | A few TB; not the constraint |

The constraint is **concurrency at the seat level** for hot shows, not
throughput in aggregate.

## Step 2 — High-level design

<pre class="diagram">
            ┌─────┐    ┌─────┐    ┌──────────────┐
   client ─▶│ CDN │ ─▶ │ LB  │ ─▶ │ Catalog API  │   browse path (read-mostly,
            └─────┘    └─────┘    └──────┬───────┘   cached aggressively)
                                         │
                                         ▼
                                ┌──────────────────┐
                                │  Redis (showtimes│
                                │  seat maps)      │
                                └──────────────────┘

                                ┌──────────────┐
   client ────────────────────▶ │ Booking API  │  hold / book / cancel
                                └──────┬───────┘
                                       │ atomic
                                       ▼
                                ┌──────────────────┐    persist
                                │ Seat-lock Service│ ──────────▶ Booking DB
                                │ (Redis cluster)  │           (sharded by show_id)
                                └──────────────────┘
                                       │
                                       ▼ payment
                                ┌──────────────┐
                                │ Payment svc  │
                                └──────────────┘
</pre>

### API contract

```text
GET  /shows?city=X&date=Y         → cached aggressively
GET  /shows/{id}/seats            → seat map + status (AVAILABLE/HELD/BOOKED)

POST /shows/{id}/holds            { seats:[A1,A2], userId }
  Idempotency-Key required
  201: { holdId, expiresAt }
  409: one or more seats unavailable

POST /holds/{id}/confirm          { paymentRef }
  201: { bookingId }
  410: hold expired
```

### Data model

```text
shows
  show_id  PK,  screen_id, movie_id, start_at, end_at, base_price, seat_map_id

seat_locks   (in Redis; ephemeral)
  key:  show:{show_id}:seat:{seat_no}
  val:  { state: HELD|BOOKED, holder_user_id, holder_hold_id, expires_at }

holds        (in SQL; for auditability)
  hold_id PK, show_id, user_id, seats[], expires_at, status (PENDING|CONFIRMED|RELEASED)

bookings
  booking_id PK, show_id, user_id, seats[], total_amount, status, payment_ref
  sharded by show_id   ◀── all writes for one show land on one shard
```

Sharding by `show_id` is critical: every seat write for a show lives on one
shard, so we can hold a per-show lock without cross-shard coordination.

## Step 3 — Deep dive

### 3a — The seat-lock state machine

```text
       AVAILABLE ── hold ──▶ HELD ── confirm ──▶ BOOKED
                              │
                              ├─ expire (~5 min) ─▶ AVAILABLE
                              └─ release         ─▶ AVAILABLE
```

The repo's `SeatLockService` implements this with `synchronized` and
`expiresAt`. The production version is the same model, with the lock living
in Redis so multiple booking-service instances see the same truth.

### 3b — Distributed seat lock — atomic acquisition

The acquire-or-fail must be **atomic across all the requested seats**. If a
user requests A1, A2, A3 and A2 is already held, *no* seat should be locked.

```lua
-- KEYS = seat keys, ARGV = { holdId, userId, expiresAt, now }
for i = 1, #KEYS do
    local v = redis.call('HGETALL', KEYS[i])
    if next(v) ~= nil then
        local state = v[2]
        local exp   = tonumber(v[8])
        if state == 'BOOKED' or (state == 'HELD' and exp > tonumber(ARGV[4])) then
            return 0     -- this seat is taken; fail the whole batch
        end
    end
end
for i = 1, #KEYS do
    redis.call('HMSET', KEYS[i],
        'state','HELD','holder_user_id',ARGV[2],
        'holder_hold_id',ARGV[1],'expires_at',ARGV[3])
end
return 1
```

Single Redis round trip, atomic on the shard. Because we shard by `show_id`,
all of one show's seat keys are on one shard — so the script works.

### 3c — Hold expiry — push vs pull

Two ways to handle "hold expires in 5 minutes":

| Approach | How | Trade-off |
|---|---|---|
| **TTL on the key** | Redis evicts the key automatically; on next read it's gone | No notifier; you lose the audit row unless you copy it to SQL first |
| **`expires_at` + lazy check** | Every read checks the timestamp; a sweeper periodically releases stale ones | Auditable; needs the sweeper |

Most production systems use **`expires_at` + lazy check + a sweeper**, because
they want to capture "hold expired without confirmation" as an event (for
analytics / fraud detection). The repo's design follows exactly this shape
(`releaseExpiredLocks(now)`).

### 3d — Confirming the hold (the payment dance)

The hardest part of booking is **straddling the boundary between your system
and the payment provider**. Naïve flow:

```text
hold seats → user pays → confirm hold → done
```

What happens if the user pays but our service crashes before confirming?
Money taken, no booking. The standard fix is **a two-phase write**:

1. **Hold + intent.** `POST /holds` creates a `PENDING` hold with an
   `expires_at` 5 minutes out.
2. **Payment with idempotency.** The user pays at the provider, supplying our
   `holdId` as the merchant reference. The provider sends us a **webhook** on
   success. The webhook is the source of truth.
3. **Confirm on webhook.** Our handler:
   - Verifies the signature on the webhook.
   - Looks up the hold by `holdId`. If `PENDING` and not expired, mark
     `CONFIRMED`, create the booking, mark seats `BOOKED` in Redis.
   - If the hold is `RELEASED` (expired before payment arrived), **refund
     automatically** and notify the user.
4. **Reconciliation job.** A daily job reconciles the payment provider's
   ledger with our bookings; mismatches go to an operations queue.

This is the same idempotency story as the rest of the book, with extra care
because the side effect (a charge) is observable to the user.

### 3e — Flash-sale traffic — the "BTS opens up" scenario

50,000 fans, one show, all hitting "buy" within 5 seconds. The seat layer
gets fierce write contention. Tactics:

- **Front the booking API with a queue.** Requests for the hot show enter a
  per-show Redis list; a single worker drains it serially. Users get a quick
  "you're in line" response with a position estimate.
- **Pre-warm the seat map** in Redis — load all of the show's seat keys before
  on-sale opens, so the first hold isn't bottlenecked on a cold cache.
- **Rate-limit per IP/account.** Bots inflate the contention; a per-IP token
  bucket trims the storm.
- **Bot challenge.** CAPTCHA / proof-of-work for very hot shows.

The seat lock itself remains the canonical answer — we add layers in front of
it so the lock isn't beaten on by 50K simultaneous callers.

### 3f — Read-heavy browse path

Browse traffic dwarfs the booking path, but it's all reads of mostly-static
data (showtimes, theaters, seat maps). Cache aggressively:

- **CDN with short TTLs** on showtimes lists (60–300 sec). Invalidation is
  rare (a show added/removed once a day).
- **Edge cache of the seat map** keyed by `(show_id, version)`. Each successful
  hold/booking *bumps the version* and the client re-fetches.
- **No DB on the read path** for typical browse. The DB is the source of truth
  but reads come from Redis / CDN.

### 3g — Consistency vs availability

This is a textbook **CP** system: if the seat-lock Redis is unreachable, we
refuse new holds rather than risk double-booking. Two relaxations are common:

- **Browse still works** during a seat-lock outage (it's pure read of cached
  data).
- **Bookings already confirmed remain valid** (they live in the SQL DB);
  showing tickets, sending QR codes — none of that depends on the lock service.

### 3h — Why we don't just use a SQL `UPDATE ... WHERE status='AVAILABLE'`

It's tempting. SQL can do row-level locking. The catch:

- **Latency**: a SQL `SELECT ... FOR UPDATE` over a network round-trip costs
  ~5 ms; Redis Lua is ~0.5 ms. At 50K/sec contention that's the difference
  between OK and down.
- **Throughput on one row**: a single hot row in InnoDB becomes a serialized
  chain of waiters. Redis is in-memory and single-threaded per-shard, but
  Lua scripts on a single shard run for microseconds.

SQL holds the **durable record** of bookings; Redis holds the **ephemeral
fast path** of seat state. They reconcile via the confirm step.

## Step 4 — Wrap up

### Bottleneck at 10× scale

10× concurrent flash sales (50 hot shows opening together) → per-show queues
amortize the load; the global system mostly scales linearly with shards. The
real risk is **payment-provider rate limits**, not our service.

### Failure modes

| Failure | Mitigation |
|---|---|
| Redis seat-lock shard down | Per-show shard failover; affected show pauses new holds; ops paged |
| Payment provider down | Don't take holds we can't complete; fail soft and queue retries |
| Webhook lost | Reconciliation job sweeps `PENDING` holds older than N min; refund or retry |
| Double-charge from retried webhook | Idempotency on webhook handler; payment provider IDs as keys |
| Stale seat map | Version bump on every booking; client refetches |

### What's out of scope

- **Seat recommendation** ("best available 2-seat block"). Solvable on top.
- **Group bookings across theaters.** Different workflow.
- **Refund flows.** Real, but a separate accounting service.

### Trade-off summary

| Choice | Take | Pay |
|---|---|---|
| Redis Lua for seat locks | Atomic, microsecond latency | One more system in the critical path |
| Shard by `show_id` | All of a show's contention lives on one shard | Hot shows hot shards (queue absorbs) |
| Webhook = source of truth | Crash-safe payment integration | Webhook reliability becomes a problem you own |
| 5-min hold TTL | Lets a user actually pay | Inventory tied up; tune per use case |

<div class="revision" markdown="1">

**Revision card — Movie Ticket Booking**

- **State machine:** AVAILABLE → HELD → BOOKED (with TTL expiry back to
  AVAILABLE). Same as the repo's `SeatLockService` — scaled out.
- **Shard by `show_id`** so all seat keys for one show land on one Redis shard
  and a Lua script can lock them all atomically.
- **CP for seat state** — refuse before double-book. Browse paths remain
  available.
- **Hold + webhook-driven confirm** for crash-safe payment.
- **Flash sales** → per-show queues + pre-warmed seat maps + bot mitigation.
- **CDN/Redis on browse path** so reads don't touch the DB.

</div>
