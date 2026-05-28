# The LLD Interview Playbook

A low-level design interview is a conversation about *one machine's worth of
code*. Throughput is not the test; clarity is. Your interviewer is asking a
narrower, harder question than they ask in HLD:

> *Given this problem, can you carve up the world into objects that read like a
> textbook, behave correctly under concurrency, and stay open to extension when
> requirements change?*

The candidates who do well don't have a bigger pattern vocabulary than everyone
else. They follow the same six steps every time, talk through them out loud, and
stop short of over-engineering. This chapter is that playbook.

## What LLD actually tests

| The signal | What that looks like in the interview |
|---|---|
| **Modeling discipline** | You name the right nouns; one class = one responsibility; relationships are explicit (composition vs inheritance vs reference). |
| **Pattern fluency** | You reach for *one* design pattern that fits the problem, not three stacked on top of each other. You can defend it in one sentence. |
| **Concurrency awareness** | You spot the race condition before the interviewer points it out. You synchronize the right thing — and only that. |
| **Extensibility** | A new requirement ("we now also do percent splits", "we now also handle bikes") changes one class, not the whole graph. |
| **Restraint** | You stop building when the design demonstrates the idea. No premature `EventBus`, no speculative interfaces. |

The last one is underrated. A senior engineer's most important skill is knowing
what *not* to build.

## A six-step playbook

<pre class="diagram">
   ┌────────────────────────────────────────────────────────────┐
   │  1. Clarify scope and requirements                         │
   │  2. Identify the core domain objects (nouns)               │
   │  3. Map behaviors and relationships (verbs)                │
   │  4. Pick the design pattern that fits                      │
   │  5. Lock down the API surface                              │
   │  6. Solve the hard part (usually concurrency)              │
   └────────────────────────────────────────────────────────────┘
              talk through every step out loud
</pre>

### Step 1 — Clarify scope and requirements

Spend the first three minutes pruning the problem to what you'll actually build.
Two short lists:

- **Functional**: the verbs the system must support. "Park a vehicle. Compute
  the fee. Show available spots."
- **Non-functional**: the qualities that change the design. Will multiple
  threads call it? Must operations be atomic? How big does the state get?

Most LLD problems have a single non-functional that drives the entire design.
For *Parking Lot* and *Movie Booking*, it's concurrency. For *ATM* and
*Vending Machine*, it's correct state transitions. For *Notification* and
*Rate Limiter*, it's extensibility (new channels / new algorithms). Name that
single quality early; it tells you which pattern to reach for.

### Step 2 — Identify the core domain objects

List the nouns. Not all of them survive — but you can't prune what you haven't
named. For *Splitwise*: `User`, `Expense`, `Split`, `Group`, `Balance`. For
*Chess*: `Piece`, `Board`, `Position`, `Player`, `Move`, `Game`.

Two rules that prevent most LLD smells:

1. **One class, one responsibility.** If you find yourself adding a second
   "and" to a class's purpose ("`Board` *and* tracks turns *and* validates
   moves"), split it.
2. **Distinguish entity from value.** A `User` has identity (an id). A
   `Position` is a value (two equal positions are interchangeable). Values
   should be immutable; entities should not be cloned needlessly.

### Step 3 — Map behaviors and relationships

For each verb in the requirements, decide *whose method it is*. The naive choice
is usually wrong. Should `Game.move(piece, to)` validate the move, or should
`piece.canMove(board, from, to)` validate it?

> **Heuristic.** Behavior lives with the data it depends on. A piece knows how a
> piece moves — `Game` does not need to switch on piece type. This is the whole
> reason Chess uses polymorphism instead of a giant `switch`.

Relationships then fall out: composition for "X owns Y's lifecycle" (a `Board`
owns its `Cells`), aggregation for "X uses Y but doesn't own it" (an `Expense`
references `Users`), inheritance only when there is a true *is-a* (a `King` is a
`Piece`; an `EmailNotificationSender` is a `NotificationSender`).

### Step 4 — Pick the design pattern that fits

A senior candidate names a pattern and justifies it in one sentence. A more
junior one lists every pattern they remember. The map between problem *shape*
and pattern is short and worth memorizing:

| If the problem says… | Reach for… | Repo example |
|---|---|---|
| "Multiple algorithms behind one interface, swap at runtime" | **Strategy** | Rate Limiter, Splitwise, Pricing |
| "Actions are only legal in certain states" | **State** | ATM, Vending Machine |
| "Tell N listeners when something changes" | **Observer** | Notification, StackOverflow reputation |
| "Choose the right concrete type based on input" | **Factory** | NotificationSenderFactory |
| "Construct a thing with many optional parts" | **Builder** | Snake & Ladder game setup |
| "Encapsulate an action as an object" | **Command** | File-system commands, ATM transactions |
| "Tree where leaves and branches share an API" | **Composite** | In-Memory File System |
| "Hand a request down a chain until one handles it" | **Chain of Responsibility** | Logging Framework |

The trap is **stacking patterns**. Use one signature pattern per design and let
plain OOP do the rest. The chapters in Part I each spotlight exactly one.

### Step 5 — Lock down the API surface

Before writing implementation, write *signatures*. This forces you to decide:

- What does each public method **take** and **return**?
- How are errors reported — **exceptions** for "can't proceed" cases, **typed
  responses** for "expected outcomes"? Stay consistent. Mixing them is one of
  the most flagged smells (the URL Shortener in the repo originally did exactly
  this, and we fixed it).
- What is **immutable** vs **mutable**? Where do we defensively copy collections
  we return?

A clean API tells you the design works before you've written a line of logic.

### Step 6 — Solve the hard part

Every LLD problem has one. Name it explicitly:

- *Parking Lot, Movie Booking, Inventory*: two threads must not give the same
  resource to two people. → `synchronized` on the assignment, or a typed lock
  object.
- *ATM, Vending, Trip lifecycle*: actions are only valid in certain states. →
  State pattern.
- *LRU, Search Autocomplete, Inverted Index*: an algorithm/data structure
  choice dominates. → name the data structure (DLL+HashMap, Trie, postings
  list) and the operation costs.
- *Logger, Notification, Splitwise*: the design must stay open to new variants
  (new appenders, new channels, new split kinds). → Strategy + Factory.

Don't bury the hard part. Lead with it: *"The interesting part of this problem
is that…"* That sentence is what an interviewer is listening for.

## Concurrency in LLD

The single most common reason interviewers fail experienced candidates on LLD
is silent concurrency bugs. Three habits prevent them:

1. **Identify the critical section by name.** Not "we'll add locks later" —
   point at the exact read-modify-write that must be atomic. *"Find a free spot,
   then mark it taken. Those two steps are one critical section."*
2. **Choose the smallest correct lock.** A method-level `synchronized` is often
   right and very explainable. A per-key lock is sometimes worth it for
   throughput; a global lock for the whole service rarely is.
3. **Don't fake it with `ConcurrentHashMap`.** A concurrent map does not make a
   compound operation thread-safe. `if (!map.containsKey(k)) map.put(k, v)` is
   a race no matter what map you use. Either use `putIfAbsent` / `compute`, or
   wrap the whole compound in a synchronized block.

> **The `while`-loop rule for `wait/notify`.** When you build a
> producer-consumer queue from primitives, the wait *must* be inside a `while`
> loop, never an `if`. After `wait()` returns, the condition that put you to
> sleep may no longer hold — another thread may have changed it before you
> re-acquired the lock — so you re-check. This is the single most common
> follow-up question on the Thread Pool chapter.

## Smells your interviewer is watching for

| Smell | What it looks like | Fix |
|---|---|---|
| `Object[]` / `Pair<Object,Object>` return | Caller casts the elements back | A tiny typed holder class (one we did in the File System chapter) |
| God class | One service does CRUD + scheduling + caching + email | Split by responsibility |
| Primitive obsession | `String userId` everywhere; `double` for money | Domain types (`UserId`, `Money`) |
| Inheritance for code reuse, not "is-a" | `OrderService extends BaseService` for shared helpers | Composition / utility classes |
| Public mutability everywhere | Service exposes its internal `List` directly | Return `Collections.unmodifiableList(...)` or a copy |
| Three stacked patterns | "It's a Strategy of Visitors with a Decorator" | One pattern. Defend it in one sentence. |
| Silent error swallowing | `catch (Exception e) { /* nothing */ }` | Propagate, log meaningfully, or convert to a typed result |

## A worked example: the six steps on Parking Lot

**1. Scope.** Multi-floor lot, multiple vehicle sizes (bike/car/truck), pluggable
pricing (flat / time-based). One non-functional dominates: **concurrent entries
must not give the same spot to two vehicles.**

**2. Nouns.** `Vehicle`, `VehicleType`, `ParkingSpot`, `SpotSize`, `ParkingFloor`,
`ParkingLot`, `ParkingTicket`, `PricingStrategy`.

**3. Behaviors.** "Find a spot matching this vehicle's size" lives on
`ParkingFloor`. "Park / release" lives on `ParkingSpot`. "Compute fee" lives in
a `PricingStrategy` — different rules can plug in. "Issue / close ticket" lives
on a `ParkingService` (the orchestrator).

**4. Pattern.** Strategy for pricing — adding a weekend rate is one class, no
other change.

**5. API.** `service.enter(vehicle) -> ParkingTicket`,
`service.exit(ticketId) -> ParkingTicket` (now closed with fee).

**6. Hard part.** `enter()` is `synchronized`: `findSpot → markOccupied →
issueTicket` is one critical section. Without that, two simultaneous calls can
both find the same free spot.

That's the whole interview, in six clean beats. The rest is just typing.

<div class="revision" markdown="1">

**Revision card — The LLD Playbook**

- **Six steps:** scope → nouns → behaviors → pattern → API → hard part.
- **One pattern per design.** Name it; defend it in a sentence.
- **Name the hard part out loud** (usually concurrency or an algorithm).
- **Smallest correct lock.** Method-level `synchronized` is often right.
- **`wait()` inside `while`, never `if`.**
- **Top smells:** `Object[]` returns, god classes, primitive obsession,
  inheritance-for-reuse, public mutability.

</div>
