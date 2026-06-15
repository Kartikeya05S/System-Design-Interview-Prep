<div class="title-page">
<div class="title">Movie Ticket Booking</div>
<div class="subtitle">A Complete System Design — LLD to Production HLD (BookMyShow / Ticketmaster)</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

A ticket booking system — BookMyShow, Fandango, Ticketmaster — is
**the textbook concurrency interview problem**. The user-visible
feature is trivial (browse shows, pick seats, pay). The architecture
underneath is a multi-layer cake of: aggressively-cached browse
paths, strictly-consistent seat locks, distributed payment
flows, flash-sale crowd control, and a webhook-driven payment
reconciliation system.

The repo's `Design BookMyShow/` already handles the LLD's hardest
part — the `SeatLockService` with synchronized locks and timed
expiry — so two users never pay for the same seat. This book takes
that LLD to the production architecture serving popular concert
sales with 50,000 simultaneous buyers in the first 5 seconds.

Two ladders:

- **The LLD ladder.** Movies, theaters, shows, seats; the seat lock
  service with timed holds; a state machine AVAILABLE → HELD →
  BOOKED with expiry.
- **The HLD ladder.** Shard-by-show seat storage in Redis with Lua
  scripts holding multi-seat atomic locks; a payment webhook as the
  source of truth; a flash-sale queue for the BTS-tickets-go-on-sale
  moment; aggressive CDN caching for the read-mostly browse paths.

Alex Xu's 4-step framework for the HLD half; the 6-step LLD
playbook for the LLD half.

# Part I — The Problem

## Chapter 1 — What movie ticket booking actually does

The user flow is short:

```text
1. Browse: "what's playing this weekend?"
2. Pick a movie and showtime.
3. See the seat map; pick seats.
4. Pay.
5. Get e-ticket + QR code.
6. Show up; QR is scanned at entry.
```

Each step is a small distributed-systems problem:

| Step | Behind the scenes |
|---|---|
| 1 | Aggressive read caching of showtimes; CDN; per-region |
| 2 | Cached show metadata; lat/lng for theater filtering |
| 3 | **Seat map state** — must be consistent; can't show a seat as available when it isn't |
| 4 | Lock the seats; redirect to payment provider; await webhook |
| 5 | Confirm on webhook; transition seats to BOOKED; send ticket |
| 6 | Scan QR; verify booking server-side |

The hard parts:
- **Steps 3-5: no double-booking.** The single most important
  invariant.
- **Step 1 + 2 are read-mostly; we cache aggressively** — CDN
  absorbs most traffic.
- **Step 4 is straddling two systems** — ours + the payment
  provider's. Idempotency is non-negotiable.
- **Flash sales** turn step 3-4 into a battle for seats among
  thousands of simultaneous users.

### Where booking lives

```text
   browse (read-mostly) ─▶ CDN ─▶ Edge cache ─▶ Catalog API ─▶ Show DB
                                                                   │
                                                              (eventually
                                                               consistent
                                                               read replicas)

   book (write, strictly consistent)
                          │
                          ▼
                ┌──────────────────────┐
                │ Booking API          │ ───┐
                │ (hold + confirm)     │    │
                └──────────┬───────────┘    │
                            │                │ Lua script (atomic)
                            ▼                │
                ┌──────────────────────┐    │
                │ Seat lock service    │ ◀──┘
                │ (Redis, sharded by   │
                │  show_id)            │
                └──────────────────────┘
                            │
                            ▼ confirm on webhook
                ┌──────────────────────┐
                │ Payment provider     │
                │ (Stripe / Razorpay)  │
                └──────────────────────┘
```

**Reading the diagram.** Two distinct paths:

- **Browse path (top):** Read-mostly. CDN absorbs the heavy
  traffic. Origin sees mostly cache misses on the long tail.
- **Book path (bottom):** Strict consistency. The seat lock
  service (Redis with Lua) holds the source of truth; payment
  webhook from the provider drives confirmation.

These two paths have **opposite** consistency requirements (CDN-
cached eventual on browse; strict on book), and the architecture
reflects that.

## Chapter 2 — Clarifying requirements (Alex Xu, Step 1)

### Functional requirements

**Must-have**
- Browse movies, theaters, shows, seat maps.
- **Hold seats** for a few minutes while user pays.
- **Pay** to confirm; **release** the hold on cancel / timeout.
- **Seat layouts vary** per screen; some seats are premium, accessible.
- **No double-booking** under any concurrency.

**Should-have**
- **Flash sales** for hot events.
- **Refunds** with a separate workflow.
- **Group bookings** (buy multiple seats together).
- **Auto-release** of expired holds.

**Out of scope**
- Movie content delivery (streaming).
- Cinema operations (staffing, cleaning).
- Loyalty programs.

### Non-functional requirements

| Quality | Target |
|---|---|
| **Browse p99 latency** | < 100 ms |
| **Hold p99 latency** | < 500 ms |
| **Strong consistency on seat ownership** | Mandatory |
| **Read availability** | 99.99% |
| **Write availability (book)** | 99.9% |
| **Flash sale burst** | 50K concurrent users in 5 seconds |

Two dominant qualities:

> *"This is a read-mostly, strongly-consistent-on-write system
> where seat-state must never lie and the payment dance must be
> idempotent."*

Memorize: **read-mostly, CP-on-seats, idempotent-payment,
flash-sale-tolerant**.

### Assumptions

1. **Identity is upstream** (login is a separate auth service).
2. **Payments handled by an external provider** (Stripe,
   Razorpay) — we don't store card data.
3. **Each show has a fixed seat map** known at create time.
4. **One booking is atomic across N seats** (group bookings).

### Out of scope

| Excluded | Why |
|---|---|
| Streaming the movie | Different product surface (Netflix-style) |
| Theater operations | Different system |
| Recommendations | Separate ML problem |
| Pricing optimization | Separate ML problem |

## Chapter 3 — Back-of-envelope estimation

### The first number: browse QPS

```text
theaters       = 50,000 globally
shows / theater / day = 10 ≈ 500,000 shows/day
browsers visiting   = 10M/day
page views          = 10M × 10 = 100M views/day
avg per second      ≈ 1,200/sec
peak factor (huge release × 100)  → 100,000+ /sec
```

**~100K browse QPS at peak** (more during a major release).

### The second number: tickets per second

```text
tickets sold per day = 5M
avg per second       ≈ 60/sec
flash sale peak (BTS concert opens):
   50K users in 5 sec = 10K req/s for 5 sec
```

**~10K hold/book requests/sec at peak during flash sales.**

### The third number: storage

```text
booking records / year  = 1.8B × 1 KB ≈ 1.8 TB/year
seat lock entries (peak in-flight) ≈ 50K × 200 B = 10 MB
show metadata ≈ 50K × 5 KB ≈ 250 MB
```

**Storage is moderate.** A single sharded SQL handles a decade.

### The fourth number: flash-sale concurrency

A BTS concert opens. 50,000 users hit "buy" within 5 seconds:

```text
unique seats targeted: maybe 5,000 in the popular price tiers
concurrent contenders per seat: 10
```

**10× contention per seat.** Without proper concurrency control,
9 of 10 attempts produce duplicate bookings. The architecture must
prevent this.

## Chapter 4 — One sentence

> *"We're building a movie-ticket booking system: aggressive CDN +
> Redis browse paths absorbing 100K+ QPS, atomic per-show
> multi-seat Lua-script locks in Redis preventing double-booking,
> payment-webhook-driven confirmation with idempotency, and a
> queueing layer for flash-sale events that lines up users
> deterministically."*
