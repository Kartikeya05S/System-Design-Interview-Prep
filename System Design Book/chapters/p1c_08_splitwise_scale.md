# Scaling Splitwise to a Real Product

The LLD's nested-map balance sheet works for one user's group. Splitwise the
company has tens of millions of users, multi-currency expenses, groups
within groups, and "settle up" flows that need to feel instant. The
interesting scaling concerns are around the **balances** and the **read
path**.

## What changes

- **Tens of millions** of users; balances across many groups per user.
- **Multi-currency** with fluctuating conversion rates.
- **Read-heavy** — users open the app to see balances far more often than
  they record expenses.
- **Push notifications** when someone adds an expense involving you.

## Back-of-envelope

| Quantity | Estimate |
|---|---|
| Users | 50M |
| Active users / day | 5M |
| Expenses added / day | 5M |
| Balance queries / day | 50M (reads dominate 10:1) |
| Balance rows per user (avg) | ~30 (counterparties) |
| Total balance rows | ~1.5B |

## High-level design

<pre class="diagram">
                              ┌──────────┐
   client ─▶ CDN ─▶ API LB ─▶ │ API tier │
                              └────┬─────┘
                                   │ write expense
                                   ▼
                          ┌──────────────────┐
                          │ Expense service  │ (sharded by group_id)
                          └────┬─────────────┘
                               │ persists + emits event
                ┌──────────────┴──────────────┐
                ▼                              ▼
       ┌─────────────────┐            ┌────────────────┐
       │ Expense DB      │            │ Kafka          │
       │ (append-mostly) │            │ expense-events │
       └─────────────────┘            └──────┬─────────┘
                                              │
                                ┌─────────────┴────────────┐
                                ▼                          ▼
                        ┌──────────────────┐   ┌──────────────────┐
                        │ Balance projector│   │ Notification     │
                        │ (updates the     │   │ worker           │
                        │  balance store)  │   └──────────────────┘
                        └────────┬─────────┘
                                  │
                                  ▼
                        ┌────────────────────┐
                        │ Balance store      │
                        │ (KV, sharded by    │
                        │ (userA, userB))    │
                        └────────────────────┘
</pre>

## The interesting twists

### Balances as a derived view (CQRS)

The LLD's nested map is fine; at scale, the **expenses are the truth** (an
append-only ledger), and **balances are a projection** built from those
events. Two big wins:

- **Recompute on demand.** If a balance is ever wrong, replay the ledger.
- **Independent scale.** Reads of `balance(userA, userB)` are O(1) lookups
  in the balance store; the expense ledger handles writes.

This is the same **CQRS / event-sourcing** pattern from the Q&A and
Inventory chapters.

### Multi-currency

An expense in EUR by users with USD home currency. Two design moves:

- **Store expenses in their native currency.** Don't convert at write time.
- **Compute balances in each user's home currency.** A balance projector
  reads the FX rate at the time of the expense (snapshot in the event) and
  the user's home currency.

If FX rates need to be reapplied (e.g., user changes home currency),
recompute from the ledger.

### Group debt simplification on demand

The LLD mentions debt simplification as an extension. In the product, it's
exposed as "simplify debts" — and it runs over a single group's net
balances. The greedy algorithm runs in milliseconds on any realistic group;
no need to precompute.

### Read path

Opening the app shows: per-friend balance, recent expenses, push for
pending settle-ups. Three cached fragments:

- **Per-pair balance** in Redis, keyed by `min(a,b):max(a,b)`. TTL short;
  invalidated on any expense involving either user.
- **Per-user friend list with totals** — a "home feed" denormalization.
- **Recent activity** — a Kafka-fed sliding window in Redis.

The expense DB sees only **writes** + the projector. User-facing reads are
all cache hits.

## What the LLD taught that still matters

- **Symmetric balance updates** are still the right model — applied by the
  projector instead of inline.
- **Strategy for split kinds** survives unchanged; each strategy emits the
  same `shares` payload.
- **Debt simplification** is a server-side query, not a stored aggregate.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Event-sourced ledger | Replayable, fixable | Projector to operate |
| Native-currency storage + home-currency view | Honest history; flexibility | More compute on read |
| Per-pair Redis cache | Fast balance queries | Invalidation on every expense |
| Greedy simplification at request | Always fresh | Recomputes each time (cheap, ok) |

<div class="revision" markdown="1">

**Revision card — Splitwise at scale**

- **CQRS / event-sourcing.** Expenses are the ledger; balances are a
  projection.
- **Multi-currency**: store native; convert on read; FX snapshot in the
  event.
- **Per-pair Redis cache** with invalidation on expenses.
- **Greedy simplification at request time** — small inputs, no need to
  precompute.
- The LLD's **symmetric balance update** survives unchanged; it just runs
  in the projector.

</div>
