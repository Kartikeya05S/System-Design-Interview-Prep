# Part II — Low-Level Design

We start with the LLD because the kernel survives unchanged across
scales. The class diagram from this Part — the `RateLimitingStrategy`
interface with three concrete algorithms — survives the trip to
production almost as-is. The atomic check-and-decrement that's
`synchronized` on one machine becomes a Lua script atomic on one
Redis shard. The shape is the same.

The repo's `Design Rate Limiter/` folder is the LLD this chapter
walks.

## Chapter 5 — The six-step playbook, applied

1. **Scope.** Build the LLD for a single-process rate limiter that
   supports three algorithms behind one interface.
2. **Nouns.** `RateLimitingStrategy` (abstract base), `FixedWindow`,
   `SlidingWindow`, `TokenBucket`, `RateLimitResponse`,
   `RateLimitStatus`, `RateLimitingService`, plus a factory.
3. **Behaviors.** Each strategy implements `allowRequest(userId) →
   RateLimitResponse`, `getStatus(userId)`, `reset(userId)`.
4. **Pattern.** **Strategy** for the algorithm; **Factory** for
   choosing it from config.
5. **API.** `service.allow(userId)`, `service.getStatus(userId)`,
   `service.reset(userId)`. Configurable strategy at construction.
6. **Hard part.** Atomic check-and-update of the counter. Without
   it, two threads see "1 token left" and both proceed → the limit
   was 100 but we let 101 through.

## Chapter 6 — The class diagram

```text
                  ┌────────────────────────────┐
                  │ RateLimitingStrategy       │ ← abstract base
                  │  + allowRequest(uid)       │
                  │  + getStatus(uid)          │
                  │  + reset(uid)              │
                  └─────────────┬──────────────┘
                                │
       ┌────────────────────────┼─────────────────────────┐
       ▼                        ▼                         ▼
┌──────────────┐       ┌──────────────────┐       ┌──────────────┐
│ FixedWindow  │       │ SlidingWindow    │       │ TokenBucket  │
│   Counter    │       │   (log of req's) │       │  (refill RT) │
└──────────────┘       └──────────────────┘       └──────────────┘

  RateLimiterFactory.create(algorithm, capacity, window) →
      returns the right RateLimitingStrategy subclass.

  RateLimitingService (orchestrator) — holds one strategy, exposes
      the same three methods, delegates.

  RateLimitResponse — { userId, status, requestsUsed, requestLimit,
      windowStart, windowEnd, message }. Returned by every call.
```

**Reading the diagram.** The whole design is a textbook Strategy
pattern. `RateLimitingStrategy` defines the common interface; three
subclasses give three algorithms. `RateLimitingService` is a thin
facade — clients hold one strategy and forward calls. **Adding a
fourth algorithm is one new class** (Open/Closed): no service code
changes, no client code changes.

This is also why the **same diagram is the HLD's diagram**, with the
strategies' implementations relocated to Redis. The contract holds.

## Chapter 7 — The three algorithms

This is the meaty interview content. **Each algorithm answers the
same question — *was this request within the limit?* — but trades
off memory, accuracy at window boundaries, and burst behavior.**

### 7.1 Fixed window counter

**Idea.** Divide time into fixed buckets (e.g., 60-second windows).
For each (user, window), count requests. Reject when count exceeds
limit.

```text
window boundary at minute 0:00     :01    :02   ...
                    │
counts:             | 38 |        | 12 |  |  3 | ...
                    └────┘        └────┘  └────┘
                  user A's        next minute's
                  count for       count
                  this minute
```

**The code** (repo's `FixedWindowRateLimiter.java`):

```java
public synchronized RateLimitResponse allowRequest(String userId) {
    long now = System.currentTimeMillis();
    userWindowStartMap.putIfAbsent(userId, now);
    userRequestCountMap.putIfAbsent(userId, new AtomicInteger(0));

    long windowStart = userWindowStartMap.get(userId);
    long windowEnd = windowStart + windowDurationMs;

    if (now >= windowEnd) {                          // window reset
        userWindowStartMap.put(userId, now);
        userRequestCountMap.put(userId, new AtomicInteger(0));
        windowStart = now;
        windowEnd = now + windowDurationMs;
    }

    AtomicInteger count = userRequestCountMap.get(userId);
    int current = count.incrementAndGet();
    RateLimitStatus status = current <= requestLimit
            ? RateLimitStatus.ALLOWED
            : RateLimitStatus.REJECTED;
    return new RateLimitResponse(userId, status, current, requestLimit,
                                 windowStart, windowEnd);
}
```

**Three things to notice:**

1. **Method-level `synchronized`.** The check-and-increment is
   atomic. Without it, two threads see the same `current`, both pass
   the limit check, both increment — we've let through more than we
   should.
2. **Window reset.** When `now ≥ windowEnd`, we reset the window
   start and the count atomically (still inside `synchronized`).
3. **The reset is *the* failure mode** of this algorithm.

**The boundary problem (the standard interview follow-up).**

> *"Suppose the limit is 100/minute. At 11:59:50, a user fires 100
> requests. At 12:00:01 they fire 100 more. They've issued 200
> requests in 11 seconds, well above the 100/minute limit. Why?"*

Because each batch lives in a different window. The fixed-window
algorithm checks "are you under your limit *in this calendar
minute*?". It doesn't see the cross-boundary cluster. **This is its
fundamental flaw.**

**Pros:**

- O(1) memory per user.
- Cheapest to implement; one counter.
- Easy to explain.

**Cons:**

- The boundary problem above: up to 2× the configured limit can
  pass through across boundaries.
- All windows reset at the same wall-clock instant, which can cause
  a "thundering herd" of requests when a popular window resets.

**Where it wins.** Cases where boundary inaccuracy is fine and
simplicity matters. Free-tier APIs where rough enforcement is OK.

### 7.2 Sliding window log

**Idea.** Store the timestamp of every recent request. To check, count
how many timestamps fall in the trailing window.

```text
user A's timestamps:
  [10:00:01, 10:00:03, 10:00:08, ...]

at time 10:00:15, with a 10-second window:
  count timestamps where ts > (10:00:15 - 10s) = ts > 10:00:05
  → 10:00:08 and any since
  → if count < limit, accept and append new ts
```

**The code** (repo's `SlidingWindowRateLimiter.java`):

```java
public synchronized RateLimitResponse allowRequest(String userId) {
    long now = System.currentTimeMillis();
    long windowStart = now - windowDurationMs;

    Deque<Long> timestamps = userRequestTimestamps.computeIfAbsent(
        userId, k -> new ArrayDeque<>());

    // Drop timestamps that aged out
    while (!timestamps.isEmpty() && timestamps.peekFirst() <= windowStart) {
        timestamps.pollFirst();
    }

    RateLimitStatus status;
    if (timestamps.size() < requestLimit) {
        timestamps.addLast(now);
        status = RateLimitStatus.ALLOWED;
    } else {
        status = RateLimitStatus.REJECTED;
    }
    return new RateLimitResponse(userId, status, timestamps.size(),
                                 requestLimit, windowStart, now + windowDurationMs);
}
```

**The whole method is `synchronized`.** The trim-then-count-then-add
is one critical section. Without it, two threads can both pass the
size check before either appends.

**Two important notes:**

- **`ArrayDeque<Long>`, not `CopyOnWriteArrayList<Long>`.** The
  repo originally used `CopyOnWriteArrayList`, which copies the
  entire backing array on every append — O(n) per request. Devastating
  under load. The repo's bug got fixed by switching to a plain
  `ArrayDeque` and synchronizing the access.

- **Pre-trim, then check.** Trim aged-out entries first; then the
  size is the *current* in-window count.

**Pros:**

- **Exact** — no boundary problem. A request 100 ms ago and a request
  10,001 ms ago are correctly counted (or not) within a 10s window.
- Smooth — no thundering herd from synchronized resets.

**Cons:**

- **O(R) memory per user**, where R is the limit. 1,000 req/min
  means up to 1,000 timestamps per user.
- More expensive — the trim is O(stale-entries) per request.

**Where it wins.** Strict accuracy required at low limits.

### 7.3 Sliding window counter (an approximation)

The compromise between fixed and sliding-log:

**Idea.** Keep counters for the **current** and **previous** window.
Estimate the sliding window's count by weighing the previous one by
the fraction of overlap.

```text
windows of 60 sec:
   [previous: 80 requests]   [current: 30 requests, 25% through]

estimated sliding count =
   previous_count × (1 - current_progress) + current_count
 = 80 × 0.75 + 30
 = 60 + 30 = 90
```

**Pros:**

- O(1) memory (two counters per user).
- Smooth — no hard boundaries.
- Good enough for almost everything.

**Cons:**

- **Assumes uniform distribution within windows.** If all of last
  window's traffic was in the first 5 seconds, the estimate
  understates current load.
- Slightly more complex than fixed window.

**Where it wins.** Most production rate limiters. Cloudflare uses
this variant.

### 7.4 Token bucket (the production default)

**Idea.** A bucket of tokens. Each request takes one. The bucket
refills at a steady rate. When empty, reject.

```text
                     refill at R tokens/sec
                          │
                          ▼
                ┌────────────────────┐
                │ TTTT TTTT ......   │   capacity = C
                │ ←  C tokens  →     │
                └────────┬───────────┘
                         │ one taken per request
                         ▼
                       request
```

**The code** (repo's `TokenBucketRateLimiter.java`):

```java
public synchronized RateLimitResponse allowRequest(String userId) {
    long now = System.currentTimeMillis();
    userTokenMap.putIfAbsent(userId, new AtomicInteger(bucketCapacity));
    userLastRefillMap.putIfAbsent(userId, now);

    refillTokens(userId, now);

    AtomicInteger tokens = userTokenMap.get(userId);
    RateLimitStatus status;
    if (tokens.get() > 0) {
        tokens.decrementAndGet();
        status = RateLimitStatus.ALLOWED;
    } else {
        status = RateLimitStatus.REJECTED;
    }
    return new RateLimitResponse(userId, status,
                                 bucketCapacity - tokens.get(),
                                 requestLimit, now - windowDurationMs,
                                 now + windowDurationMs);
}

private void refillTokens(String userId, long now) {
    long last = userLastRefillMap.getOrDefault(userId, now);
    long elapsed = now - last;
    int toAdd = (int)(elapsed * refillRatePerMs);
    if (toAdd > 0) {
        AtomicInteger tokens = userTokenMap.get(userId);
        // Cap at bucket capacity — tokens never accumulate beyond it.
        tokens.set(Math.min(tokens.get() + toAdd, bucketCapacity));
        userLastRefillMap.put(userId, now);
    }
}
```

**Three subtle but critical correctness rules**, each one worth saying
out loud in an interview:

1. **Method-level `synchronized`.** Refill + check + consume must be
   one atomic step. The repo originally lacked this — two threads
   could both decrement past zero. We fixed it.

2. **Cap at bucket capacity in refill.** The original repo code had
   `tokens.addAndGet(toAdd)` followed by a `Math.min` that didn't
   write back — tokens overflowed the bucket. Fixed to
   `tokens.set(Math.min(...))`.

3. **Lazy refill, not periodic.** We don't run a timer adding tokens
   every millisecond. We refill *on read*, computing
   `tokens_to_add = elapsed × rate`. Saves CPU dramatically; the
   accuracy is the same.

**Why it's the production default:**

- **O(1) memory** per user.
- **Smooth refill** — no thundering herds.
- **Allows controlled bursts** up to bucket capacity, which is what
  product owners actually want ("60 per minute, can fire all 60 at
  once if they've been idle").
- **Simple math** — one rate, one capacity, one timestamp.

**Pros:**

- All of the above.

**Cons:**

- Slightly more involved than fixed window (refill rate + capacity vs
  one counter).

**Where it wins.** **Almost everywhere.** Stripe, AWS, Cloudflare,
GitHub — all token-bucket variants for their public APIs.

### 7.5 Leaky bucket (a brief mention)

A close cousin of token bucket — instead of "tokens drain when used,"
imagine **requests fill a leaky bucket** and overflow is rejected.
Same math, inverted framing. Less common in API rate limiting; more
common in network traffic shaping.

### 7.6 Comparison table

| Algorithm | Memory/user | Burst behavior | Boundary accuracy | Default for |
|---|---|---|---|---|
| Fixed window | O(1) | Allows 2× at boundary | Low | When simplicity matters most |
| Sliding window log | O(R) | Exact | High | Strict accuracy, low limits |
| Sliding window counter | O(1) | Smooth, approximate | Medium-high | When approximate is OK |
| **Token bucket** | O(1) | Smooth, allows bursts | High | **Production default** |
| Leaky bucket | O(1) | No bursts | High | Network traffic shaping |

## Chapter 8 — Code walkthrough: the orchestrator

```java
public class RateLimitingService {
    private final RateLimitingStrategy strategy;

    public RateLimitingService(RateLimitingStrategy strategy) {
        this.strategy = strategy;
    }

    public RateLimitResponse allow(String userId) {
        return strategy.allowRequest(userId);
    }

    public RateLimitResponse getStatus(String userId) {
        return strategy.getStatus(userId);
    }

    public void reset(String userId) {
        strategy.reset(userId);
    }
}
```

That's it. The service is a **pure delegate** — no logic of its own.

Why this matters: when we go distributed in Part III, the strategy
*becomes* a class whose internals talk to Redis. The service
doesn't change. Tests that mocked the strategy in the LLD still
work in the HLD.

## Chapter 9 — Concurrency: enumerate every race

For each algorithm, list every race we know about and how it's fixed.

### Fixed window

| Race | Fix |
|---|---|
| Two threads increment past limit | `synchronized` on the whole method |
| Window reset happens twice | Reset + set are both inside `synchronized` |
| `putIfAbsent` returns null on cold start | Yes, but the next `get` returns the value — fine |

### Sliding window log

| Race | Fix |
|---|---|
| Trim + check + append not atomic | `synchronized` on the whole method |
| Map gets corrupted on concurrent puts | `ConcurrentHashMap` for the map of deques |
| Deque mutation from multiple threads | Each user's deque is accessed only inside the `synchronized` block |

### Token bucket

| Race | Fix |
|---|---|
| Two threads both decrement to negative | `synchronized` on `allowRequest` |
| Refill overshoots capacity | `tokens.set(Math.min(...))` — *not* `addAndGet` |
| Refill while another thread checks | Refill happens inside `synchronized`, atomic |

### The big lesson

For every algorithm, **the read-modify-write must be one critical
section**. Naive `ConcurrentHashMap` + `AtomicInteger.incrementAndGet`
is **not enough** — those primitives are atomic individually but not
in composition.

This is the lesson interviewers love to probe: *"Why isn't
`AtomicInteger` alone sufficient?"* Because the check-then-decrement
is two operations; an atomic individual op doesn't make a compound op
atomic.

## Chapter 10 — Testing strategy

Each algorithm needs three categories of tests.

### Correctness (single-threaded)

| Scenario | Assertion |
|---|---|
| 100 requests at limit 100 | All 100 allowed |
| 101st request | Rejected |
| Wait window, retry | First request of next window allowed |
| Burst above limit | Rejected for excess |
| Reset works | After `reset(userId)`, count starts at 0 |

### Concurrency (multi-threaded)

| Scenario | Assertion |
|---|---|
| 10 threads each making 100 requests, limit 100 | Exactly 100 allowed across all threads |
| Mixed allow/getStatus/reset | No deadlock; no corrupted state |
| Different userIds | Independent — A's limit doesn't affect B's |

### Boundary behavior

| Scenario | Assertion |
|---|---|
| Fixed window at exactly windowEnd | Treated as new window |
| Token bucket: idle 60s | Bucket fills to capacity, not beyond |
| Sliding log: timestamp exactly at boundary | Treated as out-of-window |

## Chapter 11 — Trade-offs at the LLD level

| Choice | Take | Pay |
|---|---|---|
| Strategy pattern | New algorithms drop in cleanly | One interface per algorithm |
| Method-level `synchronized` | Simple, correct | Serializes per-user state |
| Per-user state in `ConcurrentHashMap` | Concurrent safe at the map level | Compound ops still need `synchronized` |
| Lazy token refill | Zero CPU when idle | Slight delay in token visibility |
| `AtomicInteger` *inside* `synchronized` | Defense in depth | Slight overhead — minor |

## Chapter 12 — Wrap-up of Part II

Five things on the whiteboard if you stand up and walk through the
LLD:

1. **Five classes.** `RateLimitingStrategy` abstract base + three
   concrete + `RateLimitingService` orchestrator.
2. **One signature pattern.** Strategy.
3. **Three algorithms.** Fixed-window (cheap), sliding-window
   (exact), token-bucket (production default).
4. **One concurrency lesson.** `synchronized` on the whole compound
   operation; atomic primitives aren't enough.
5. **One named hard part.** Atomic check-and-decrement of the
   counter.

Same five points apply at production scale; the `synchronized` block
becomes a Redis Lua script. The pattern doesn't change.
