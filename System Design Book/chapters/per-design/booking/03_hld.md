# Part III — High-Level Design

The LLD's service-wide synchronized lock works for one process. In
production we have hundreds of API pods serving thousands of shows;
the lock has to be **per-show**, **atomic**, and **distributed**.
Redis Lua scripts give us this exactly.

Alex Xu's four steps.

## Chapter 12 — Step 1 recap

From Part I:
- 100K browse QPS at peak; 10K hold/book requests/sec during
  flash sales.
- 1.8 TB/year of booking records; 10 MB of in-flight locks.
- Strict consistency on seat ownership; payment idempotency.
- Flash sales: 50K users in 5 sec.

Dominant qualities: **read-mostly, CP-on-seats, idempotent-payment,
flash-sale-tolerant**.

## Chapter 13 — Step 2: propose the design

### 13.1 The architecture

<pre class="diagram">
                    BROWSE PATH (read-mostly)
                    ────────────────────────
   user ─▶ CDN ─▶ ┌────────────┐ ─▶ ┌──────────────┐
                  │ Edge cache │    │ Catalog API  │
                  └────────────┘    └──────┬───────┘
                                            │
                                            ▼
                                  ┌────────────────────┐
                                  │ Show / theater /   │
                                  │ movie DB           │
                                  │ (read replicas)    │
                                  └────────────────────┘

                    BOOK PATH (strictly consistent)
                    ──────────────────────────────
   user ─▶ ┌──────────────────┐
           │ Flash-sale queue │ ← (only for hot shows)
           │ (Redis ZSET)     │
           └─────────┬────────┘
                     │ paced
                     ▼
           ┌────────────────────┐
           │ Booking API         │
           └─────────┬──────────┘
                     │
                     ▼
           ┌────────────────────────┐    Lua script (atomic)
           │ Seat lock service       │ ←────────────────┐
           │ (Redis cluster,         │                  │
           │  sharded by show_id)    │                  │
           └─────────┬──────────────┘                  │
                     │ on success                      │
                     ▼                                  │
           ┌────────────────────────┐                  │
           │ Booking DB              │ ←── pending booking record
           │ (sharded by show_id)    │
           └─────────┬──────────────┘
                     │
                     ▼ redirect to payment
           ┌────────────────────────┐
           │ Payment provider       │ ── webhook ───────▶ Booking API
           │ (Stripe / Razorpay)    │
           └────────────────────────┘                    │
                                                          ▼
                                            confirm booking;
                                            release lock → BOOKED
</pre>

**Reading the diagram.** Two paths:

**Browse path (top):** Read-mostly. CDN → edge cache → API → read
replicas. Eventually consistent. Stale data (a few seconds) is
fine for showtimes.

**Book path (bottom):**
1. For hot shows (flash sales), users go through a **queue** that
   paces them (chapter 17). Most shows skip this.
2. **Booking API** receives the lock request.
3. **Seat lock service** runs an atomic Lua script on the
   per-show Redis shard.
4. On success, a **pending booking** is created; user is
   redirected to payment.
5. Payment provider processes; sends a **webhook** to us.
6. We **confirm** the booking; lock transitions to BOOKED.
7. If user abandons or payment fails, lock auto-expires.

The asymmetry — eventual on browse, strict on book — is the design
choice.

### 13.2 API contract

```text
# Browse (read)
GET /v1/movies?city=mumbai&date=2026-05-30
  → { movies: [...] }
  Cache-Control: public, max-age=300

GET /v1/shows?movieId=m1&city=mumbai
  → { shows: [...] }

GET /v1/shows/{showId}/seats
  → { seats: [{number, status, price, tier}], lastUpdated }

# Book (write)
POST /v1/shows/{showId}/holds
  body: { seatNumbers: ["A1","A2"], userId }
  Idempotency-Key: <client-supplied>
  → 201 { holdId, expiresAt }            (5-min hold)
  → 409 (one or more seats unavailable)
  → 429 (flash sale: rate-limited; queue position returned)

POST /v1/holds/{holdId}/confirm
  body: { paymentId }
  → 200 { bookingId, qrCode }

DELETE /v1/holds/{holdId}                (manual release)
  → 204
```

### 13.3 Data model

```text
movies                  (read-mostly; small)
  movie_id PK, title, language, duration, genres

theaters
  theater_id PK, name, city, lat, lng, address

screens
  screen_id PK, theater_id, layout_id

shows
  show_id PK, screen_id, movie_id, start_at, end_at, base_price

seats                   (per screen, denormalized for fast read)
  seat_id PK, screen_id, seat_number, tier, position

seat_state              (Redis, per show, NOT SQL)
  key: show:{show_id}:seats
  type: HASH
  fields: seat_number → {status, locked_by, expires_at}

bookings                (sharded by show_id)
  booking_id PK, user_id, show_id, seat_numbers, total_amount,
  status (PENDING / CONFIRMED / CANCELLED), payment_id,
  created_at, confirmed_at

idempotency             (Redis, TTL 24h)
  key: idem:{user_id}:{idem_key} → hold_id
```

**Two storage decisions to call out:**

1. **Seat state lives in Redis, not SQL.** A SQL row per seat with
   row-level locking would be too slow for flash sales. Redis Lua
   atomicity is microsecond-fast.

2. **Bookings are sharded by show_id.** All bookings for one show
   live on one shard — including the seat locks. **Locality**
   makes the atomic lock cheap.

## Chapter 14 — Step 3: Deep dive — atomic multi-seat lock

The single hardest part of the design.

### 14.1 The Lua script

A single Lua script does the entire **check-then-lock** atomically
on the per-show Redis shard:

```lua
-- KEYS[1] = "show:{show_id}:seats" hash key
-- ARGV[1]   = userId
-- ARGV[2]   = holdId (new)
-- ARGV[3]   = expiresAt (epoch sec)
-- ARGV[4]   = now (epoch sec)
-- ARGV[5..] = requested seat_numbers

local key = KEYS[1]
local seat_count = #ARGV - 4

-- Step 1: Check ALL requested seats are available.
for i = 1, seat_count do
    local seat_num = ARGV[4 + i]
    local current = redis.call('HGET', key, seat_num)
    if current then
        local parts = cjson.decode(current)
        if parts.status == 'BOOKED' then
            return 0   -- bail; lock nothing
        end
        if parts.status == 'HELD' and tonumber(parts.expires_at) > tonumber(ARGV[4]) then
            return 0   -- still actively held by someone else
        end
    end
end

-- Step 2: Lock all of them.
for i = 1, seat_count do
    local seat_num = ARGV[4 + i]
    local val = cjson.encode({
        status = 'HELD',
        locked_by = ARGV[1],
        hold_id = ARGV[2],
        expires_at = tonumber(ARGV[3])
    })
    redis.call('HSET', key, seat_num, val)
end

return 1
```

**The whole script runs atomically per Redis shard.** Two
simultaneous locks for overlapping seats: one returns 1, the
other returns 0. The second user retries with different seats
(or sees "sold out").

### 14.2 Why this works

- **Per-show shard.** All seats for one show on one Redis shard,
  so the script is local to that shard.
- **Atomic per shard.** Redis runs one Lua script at a time per
  shard. No interleaving.
- **Check-then-lock structure.** Same as LLD: ensure every seat
  available before locking any.

### 14.3 The hold flow end-to-end

```python
def hold(show_id, seat_numbers, user_id, idem_key=None):
    # 0. Idempotency check.
    if idem_key:
        existing = redis.get(f"idem:{user_id}:{idem_key}")
        if existing:
            return load_hold(existing)

    # 1. Run the Lua script.
    hold_id = generate_id()
    now = int(time.time())
    expires_at = now + 300   # 5-minute hold
    result = redis.evalsha(LOCK_SCRIPT_SHA,
                            1, f"show:{show_id}:seats",
                            user_id, hold_id, expires_at, now,
                            *seat_numbers)
    if result == 0:
        raise Conflict("seats not available")

    # 2. Record the pending booking.
    booking_db.insert(Booking(
        id=hold_id, user_id=user_id, show_id=show_id,
        seats=seat_numbers, status="PENDING", expires_at=expires_at
    ))

    # 3. Store idempotency mapping.
    if idem_key:
        redis.setex(f"idem:{user_id}:{idem_key}", 86400, hold_id)

    return hold_id, expires_at
```

The whole hold takes ~10 ms (Redis Lua + SQL insert).

## Chapter 15 — Step 3: Deep dive — payment

Bookings straddle our system and the payment provider's. Two-phase
confirmation:

```text
1. User locks seats (we have a hold).
2. We redirect user to payment provider (Stripe).
   - Pass our booking_id as metadata.
3. User pays at provider.
4. Provider's webhook calls us with payment status.
5. If success: confirm hold → seats BOOKED.
6. If failure: release hold → seats AVAILABLE.
7. If timeout: hold auto-expires → seats AVAILABLE.
```

### 15.1 Why webhook is source of truth

The user's browser is unreliable. They might:
- Pay successfully, then close the tab before we know.
- Fail payment, then refresh and see "still pending."

**The webhook is the only authoritative signal.** The browser is
hint-only.

### 15.2 The confirm handler

```python
@webhook
def payment_webhook(event):
    # Verify webhook signature.
    if not verify_signature(event):
        return 401

    booking_id = event.metadata['booking_id']
    booking = booking_db.get(booking_id)

    # Idempotency: payment provider may retry the webhook.
    if booking.status != "PENDING":
        return 200   # already processed; no-op

    if event.status == "succeeded":
        # Atomically transition seats to BOOKED.
        result = redis.evalsha(CONFIRM_SCRIPT_SHA,
                                1, f"show:{booking.show_id}:seats",
                                booking.user_id, booking.id,
                                *booking.seat_numbers)
        if result == 1:
            booking_db.update(booking.id, status="CONFIRMED")
            send_ticket(booking)
        else:
            # Lock already expired between hold and confirm
            # Refund and notify user.
            refund(event.payment_id)
            booking_db.update(booking.id, status="EXPIRED_AT_CONFIRM")
    else:
        booking_db.update(booking.id, status="PAYMENT_FAILED")

    return 200
```

**Three details:**

1. **Idempotency check** on `booking.status`. Webhook may be sent
   multiple times by the provider.
2. **Confirm Lua script** atomically transitions HELD → BOOKED.
   If the lock expired (rare), refund.
3. **Webhook returns 200 quickly**. Heavy work (sending ticket
   email) is async.

### 15.3 The expired-at-confirm race

Suppose:
- t=0: user locks seats (5-min hold).
- t=300: hold expires.
- t=301: payment succeeds; webhook fires.
- t=302: confirm fails because lock expired.

**Result**: payment was taken, but seats are released. We must
**refund automatically**. The race is rare (payment usually
completes well before hold expires) but the refund flow is
**non-negotiable** — we never keep money for a non-existent
booking.

## Chapter 16 — Step 3: Deep dive — flash sales

A popular concert opens. 50,000 users hit "buy" within 5 seconds.

### 16.1 The naive failure

Without queue: 50K simultaneous Lock requests arrive at the per-show
Redis shard. Each runs a Lua script. Each script is microseconds,
but 50K × microseconds = ~5 seconds of Redis CPU. **The shard
melts**; tail latency spikes; users see timeouts.

### 16.2 The queue solution

```text
Hot show is marked "queue_enabled" by admins.

When user clicks "buy":
1. They're enrolled in a queue (Redis ZSET, scored by join time).
2. The queue admits N users per second (say, 100).
3. Each admitted user gets a brief window (10 sec) to try locking.
4. If they succeed → proceed to payment.
5. If they don't pick seats in time → they're out.

Queue state:
  key: queue:{show_id}
  type: ZSET
  member: user_id, score: join_ts

Admission worker:
  every 100ms, ZPOPMIN N users; send them through to the lock
  endpoint.
```

**The queue paces the system**. Instead of 50K simultaneous
attempts, the lock service sees 100/sec sustained for 500 seconds.
Manageable.

### 16.3 The user experience

The user sees:
```
"You're number 12,345 in line.
 Estimated wait: 2 minutes."
```

When they're admitted, they get to pick seats. The UX is honest
— users know they're in a queue; nobody is silently disappointed.

### 16.4 Pre-warming the shard

Before a known flash sale (e.g., a major concert on-sale time),
we **pre-warm** the Redis shard:

- Pre-load the seat state.
- Pre-compile the Lua scripts.
- Scale up Redis cluster nodes.
- Increase rate limits temporarily.

Pre-warming is a checklist before a known event. Surprise virality
falls back to the auto-scaler.

## Chapter 17 — Step 3: Deep dive — browse path

The browse path is **read-mostly**. Cached aggressively.

```text
GET /v1/movies?city=mumbai&date=2026-05-30
   → CDN check (TTL 5 min) → API → DB
```

**Cache layers:**
1. **CDN edge cache** — first stop; absorbs ~90% of traffic.
2. **API in-process cache** — keyed by query; 60-second TTL.
3. **Redis cache** — keyed by query; 5-minute TTL.
4. **Read replicas** — eventual consistency from primary.

**Eventual consistency is fine for browse**. A user who sees a
show that's just sold out — when they try to lock seats, the lock
fails. They retry; the second attempt sees the updated state. UX
is not perfect but not broken.

### 17.1 Seat map staleness

```text
GET /v1/shows/{showId}/seats
```

This is more delicate — users decide which seats to pick from this
response. A stale response that shows BOOKED seats as AVAILABLE
leads to disappointed lock attempts.

**Solution**: cache for a short TTL (30 sec) with **stale-while-
revalidate**. Or fetch live from Redis (it's fast).

For very hot shows, the seat map is **always live** — no cache
between user and Redis seat-state.

## Chapter 18 — Step 4: Wrap up

### 18.1 At 10× scale

10× browse = 1M QPS. CDN absorbs almost all. Origin sees ~100K/s.
Redis cluster scales linearly.

### 18.2 At 100× scale

100× flash sales mean dozens of major concerts on-sale concurrently
worldwide. Each needs its own queue; admission workers scale out.
Pre-warming becomes routine; SREs have runbooks.

### 18.3 Failure modes

| Failure | Mitigation |
|---|---|
| Per-show Redis shard down | Replica takeover; brief 30s of failed locks |
| Payment webhook lost | Reconciliation job sweeps PENDING bookings hourly |
| Browser closes during payment | Hold auto-expires; user can retry |
| Queue worker crashes | Other workers continue; restarted automatically |
| Pre-warm forgotten | Auto-scaler reactively scales; brief outage |
| Double-spend on retry | Idempotency-Key catches it |
| Hold expires during legitimate payment | Auto-refund and apologize |

### 18.4 What's out of scope

- **Theater operations** (cleaning, staffing).
- **Loyalty programs** (separate service).
- **Group bookings spanning multiple shows.**
- **Pricing optimization** (separate ML).

### 18.5 Trade-off summary

| Choice | Take | Pay |
|---|---|---|
| Per-show Redis shard | Atomic lock locality | Hot show = hot shard |
| Lua-script atomic multi-seat lock | Microsecond correctness | Redis dependency |
| Payment webhook as source of truth | Robust to browser failures | Webhook reliability dance |
| Idempotency-Key on holds | Safe retries | Tiny extra storage |
| Flash-sale queue | Bounded contention | Worse UX (queue) for hot shows |
| Aggressive browse caching | Massive read absorption | Slight staleness on seat maps |
| Sharded booking DB by show_id | Locality with locks | Operational complexity |
