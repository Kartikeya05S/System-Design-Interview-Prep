# Part II — Low-Level Design

The LLD is one process holding the seat map and the lock service.
The repo's `Design BookMyShow/` folder is the model — the
`SeatLockService` is exactly the right shape for the LLD.

## Chapter 5 — The six-step playbook

1. **Scope.** One process. Movies, theaters, shows, seats; the
   lock service with timed holds.
2. **Nouns.** `Movie`, `Theater`, `Screen`, `Show`, `Seat`,
   `SeatStatus`, `Booking`, `User`, `SeatLockService`,
   `BookingService`.
3. **Behaviors.** `lockSeats(show, seats, user, now)`,
   `confirmSeats(seats, user)`, `releaseExpiredLocks(show, now)`.
4. **Pattern.** **State** (Seat: AVAILABLE → HELD → BOOKED with
   expiry).
5. **API.** Above + `getAvailableSeats(show)`.
6. **Hard part.** **Atomic multi-seat lock.** If user requests A1,
   A2, A3, all three must lock atomically — or none of them.

## Chapter 6 — The class diagram

```text
                ┌──────────────────────┐
                │ Movie                │
                │  id, title, duration │
                └──────────────────────┘

                ┌──────────────────────┐
                │ Theater              │
                │  id, name, city      │
                │  screens: [Screen]   │
                └─────────┬────────────┘
                          │ owns
                          ▼
                ┌──────────────────────┐
                │ Screen               │
                │  id, layout          │
                │  seats: [Seat]       │
                │  shows: [Show]       │
                └────────┬─────────────┘
                          │
                          ▼
                ┌──────────────────────┐
                │ Show                 │
                │  id, movie, screen,  │
                │   startAt, endAt     │
                └──────────────────────┘

                ┌──────────────────────┐
                │ Seat                 │
                │  seatNumber          │
                │  status: SeatStatus  │
                │  lockedByUserId      │
                │  expiresAt           │
                └──────────────────────┘

                ┌──────────────────────┐
                │ Booking              │
                │  id, user, show,     │
                │  seats: [Seat]       │
                │  totalAmount         │
                │  status (PENDING /   │
                │   CONFIRMED /        │
                │   CANCELLED)         │
                └──────────────────────┘

   SeatLockService:
     synchronized lockSeats(show, seatNumbers, user, now)
     synchronized confirmSeats(seats, user)
     synchronized releaseExpiredLocks(show, now)
```

**Reading the diagram.** Five entities, one service:

- **Movie / Theater / Screen / Show / Seat** is the hierarchy.
- **Booking** is the user's purchase across many seats.
- **SeatLockService** is the concurrency-control class with three
  synchronized methods.

The signature pattern is **State** on seats with timed expiry.
The signature hard part is **multi-seat atomic lock** — the whole
N-seat batch must succeed atomically or none of them.

## Chapter 7 — Code walkthrough

### 7.1 The `Seat` and `SeatStatus`

```java
public enum SeatStatus { AVAILABLE, HELD, BOOKED }

public class Seat {
    private final String seatNumber;
    private SeatStatus status = SeatStatus.AVAILABLE;
    private String lockedByUserId;
    private LocalDateTime expiresAt;
    private SeatTier tier;          // STANDARD / PREMIUM / RECLINER
    private int basePrice;

    public boolean isAvailable(LocalDateTime now) {
        if (status == SeatStatus.AVAILABLE) return true;
        if (status == SeatStatus.HELD && expiresAt.isBefore(now)) {
            return true;   // expired hold = available
        }
        return false;
    }

    public boolean isLocked(LocalDateTime now) {
        return status == SeatStatus.HELD && expiresAt.isAfter(now);
    }

    public void lock(String userId, LocalDateTime expiresAt) {
        this.status = SeatStatus.HELD;
        this.lockedByUserId = userId;
        this.expiresAt = expiresAt;
    }

    public void unlock() {
        this.status = SeatStatus.AVAILABLE;
        this.lockedByUserId = null;
        this.expiresAt = null;
    }
}
```

**Three things:**

1. **`isAvailable(now)` is the source of truth.** It returns true
   for both naturally available seats AND held seats whose hold
   expired (lazy expiration).
2. **`isLocked(now)`** is the inverse — actively held.
3. **State transitions are encapsulated** in `lock` and `unlock`
   methods. Outside callers never directly mutate the fields.

### 7.2 The `SeatLockService.lockSeats` (the hot path)

```java
public synchronized List<Seat> lockSeats(Show show, List<String> seatNumbers,
                                          User user, LocalDateTime now) {
    Set<String> required = new HashSet<>(seatNumbers);
    Map<String, Seat> seatsByNumber = show.getScreen().getSeatsMap();

    // Step 1: Check ALL requested seats are available.
    List<Seat> targets = new ArrayList<>();
    for (String num : seatNumbers) {
        Seat seat = seatsByNumber.get(num);
        if (seat == null || !seat.isAvailable(now)) {
            return Collections.emptyList();          // bail; lock nothing
        }
        targets.add(seat);
    }

    // Step 2: Lock all of them.
    LocalDateTime expiresAt = now.plus(holdDuration);
    for (Seat seat : targets) {
        seat.lock(user.getUserId(), expiresAt);
    }
    return targets;
}
```

**The whole method is `synchronized`.** This is the LLD's solution
to the multi-seat atomicity problem:

- Two users request overlapping seats. Without `synchronized`, the
  first could lock A1 while the second locks A2 — then both find
  A3 available, both lock it.
- With `synchronized`, the second waits; sees A1 already taken;
  bails entirely; tries different seats.

**Notice the two-step structure**:

1. **Check all** — confirm every requested seat is available. If
   any is taken, bail without locking anything.
2. **Lock all** — having confirmed availability, lock the entire
   batch.

This **all-or-nothing semantics** is what the user expects:
"the system showed me 5 seats; I picked them; either I get all 5
or none."

### 7.3 The `confirmSeats`

```java
public synchronized void confirmSeats(List<Seat> seats, User user) {
    for (Seat seat : seats) {
        if (!seat.getLockedByUserId().equals(user.getUserId())) {
            throw new IllegalStateException("Seat not held by user");
        }
        seat.setStatus(SeatStatus.BOOKED);
        seat.setLockedByUserId(null);
        seat.setExpiresAt(null);
    }
}
```

Called after payment succeeds. The user's lock becomes a permanent
BOOKED. Checks ownership defensively.

### 7.4 The `releaseExpiredLocks`

```java
public synchronized void releaseExpiredLocks(Show show, LocalDateTime now) {
    for (Seat seat : show.getScreen().getSeats()) {
        if (seat.isLocked(now)) continue;        // still locked
        if (seat.getStatus() == SeatStatus.HELD) {
            // Hold expired
            seat.unlock();
        }
    }
}
```

Background job runs periodically. Sweeps expired holds back to
AVAILABLE.

**Important:** the `isAvailable(now)` check in `lockSeats` *already*
treats expired holds as available. So even without this sweeper,
the system works correctly. The sweeper is for **resource
cleanliness** (the `lockedByUserId` and `expiresAt` fields
shouldn't linger on AVAILABLE seats).

## Chapter 8 — Concurrency

| Race | LLD fix | HLD equivalent |
|---|---|---|
| Two users request overlapping seats | `synchronized lockSeats` is service-wide | Lua script per (show_id) shard |
| User retries lock during in-flight processing | Service-level synchronized | Idempotency key on lock request |
| Expired hold reclaimed by new request | `isAvailable(now)` handles automatically | Same |
| Confirmation after another user's expired hold reclaimed it | Confirm verifies ownership | Same |
| Concurrent confirm + release | `synchronized` for both methods | Lua-scripted state transition |

The crucial invariants:
- **One seat, one booking** — guaranteed by the atomic lock.
- **All-or-nothing on multi-seat requests** — guaranteed by the
  check-then-lock structure.

## Chapter 9 — Tests

| Scenario | Assertion |
|---|---|
| Lock available seats | Returns the locked seats; their status is HELD |
| Lock seats where one is taken | Returns empty list; nothing locked |
| Two users race for overlapping seats | One wins; other gets empty |
| User locks, lets hold expire, retries | Second lock succeeds (was reclaimed) |
| Two requests simultaneously for the same seat | Exactly one wins |
| 50K concurrent lock attempts | All correctly resolved; no double-booking |

## Chapter 10 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Service-wide `synchronized` | Simple, correct | Single bottleneck per process; HLD distributes |
| Check-then-lock structure | All-or-nothing semantics | Slightly more code than naive |
| Lazy expiration in `isAvailable` | No background thread needed | Expired seats still consume memory until sweep |
| Periodic sweeper | Memory hygiene | Background thread to operate |
| Status + expiresAt fields | Recoverable; auditable | Slightly more memory per seat |

## Chapter 11 — Wrap-up

Five things on the whiteboard:

1. **Six entities + one service.** Movie/Theater/Screen/Show/Seat,
   Booking, SeatLockService.
2. **State pattern** with timed expiry on seats: AVAILABLE → HELD →
   BOOKED.
3. **`synchronized lockSeats`** for service-wide atomic multi-seat
   lock.
4. **Check-then-lock** structure for all-or-nothing semantics.
5. **Hard part:** atomic multi-seat lock. Solved by service-wide
   sync in LLD; per-show Lua script in HLD.

The LLD survives to HLD with one change: `synchronized` becomes a
Lua script on a per-show Redis shard. The state machine and
check-then-lock structure are identical.
