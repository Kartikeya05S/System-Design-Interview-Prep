<div class="title-page">
<div class="title">Splitwise</div>
<div class="subtitle">A Complete System Design — LLD + Scaling to a Real Product</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

Splitwise is a favourite of product-company LLD rounds. It's
**Strategy + bookkeeping** — a clean pattern for the three "split
kinds" and a clever data model for balances that nets debts in
both directions so books never bloat.

# Part I — The Problem

## Chapter 1 — What Splitwise does

```text
Alice pays $300 dinner; split equally among Alice, Bob, Charlie.
  → Bob owes Alice $100. Charlie owes Alice $100.

Bob pays $100 cab; exact split: Bob $20, Charlie $80.
  → Charlie owes Bob $80. (Bob's own $20 he paid himself.)

Charlie pays $200 hotel; percent split: Alice 50%, Bob 30%, Charlie 20%.
  → Alice owes Charlie $100. Bob owes Charlie $60.

(Net: Bob owes Alice $100; Charlie owes Bob $20; Alice ↔ Charlie cancel.)

Bob settles $50 to Alice.
  → Bob owes Alice $50.
```

The interesting part: balances **net automatically** — when A
owes B and B owes A, they cancel.

## Chapter 2 — Requirements

### Functional
- Add **users**.
- Record **expenses**: who paid, total, who shares.
- Three **split kinds**: equal, exact, percent.
- **Track balances**: who owes whom.
- **Settle up** with direct payments.
- Show balances (all / per user).

### Non-functional
- **Extensible**: new split kinds drop in.
- **Net automatically** — no double-counting.

### Out of scope
- Multi-currency (covered in scale-up).
- Groups, debt simplification (mentioned).

## Chapter 3 — One sentence

> *"Three Strategy implementations for split kinds + a nested-map
> balance store that updates symmetrically so debts net
> automatically."*

# Part II — Low-Level Design

## Chapter 4 — The class diagram

```text
                ┌──────────────────────┐
                │ ExpenseManager       │
                │  users: Map           │
                │  expenses: List       │
                │  balances:            │ key: payer → counterparty → amount
                │   Map<id,Map<id,$>>   │ (a owes b)
                │  ──────               │
                │  addUser(u)           │
                │  addExpense(...)      │
                │  settleUp(from,to,$)  │
                │  showBalances()       │
                └──────────┬───────────┘
                            │
              ┌─────────────┼─────────────┐
              ▼             ▼             ▼
         ┌────────┐    ┌────────┐   ┌──────────────────┐
         │ User   │    │Expense │   │ SplitStrategy    │
         │ id     │    │ payer  │   │  computeShares() │
         │ name   │    │ amount │   └────┬─────────────┘
         └────────┘    │ shares │        │
                       └────────┘  ┌─────┼─────┐
                                   ▼     ▼     ▼
                              EqualSplit   ExactSplit   PercentSplit
```

**Reading the diagram.** Three split strategies; `ExpenseManager`
owns the balance matrix; updates both directions on every change.

## Chapter 5 — The Strategy pattern

```java
public interface SplitStrategy {
    Map<String, Double> computeShares(
        double totalAmount,
        List<String> participantIds,
        List<Double> values);
}

public class EqualSplit implements SplitStrategy {
    public Map<String, Double> computeShares(double total, List<String> ids, List<Double> v) {
        Map<String, Double> shares = new LinkedHashMap<>();
        int n = ids.size();
        double each = round2(total / n);
        double assigned = 0;
        for (int i = 0; i < n; i++) {
            double share = (i == n - 1) ? round2(total - assigned) : each;
            shares.put(ids.get(i), share);
            assigned += share;
        }
        return shares;
    }
}

public class ExactSplit implements SplitStrategy {
    public Map<String, Double> computeShares(double total, List<String> ids, List<Double> values) {
        double sum = values.stream().mapToDouble(Double::doubleValue).sum();
        if (Math.abs(sum - total) > 0.01)
            throw new IllegalArgumentException("Exact amounts must sum to total");
        Map<String, Double> shares = new LinkedHashMap<>();
        for (int i = 0; i < ids.size(); i++) shares.put(ids.get(i), values.get(i));
        return shares;
    }
}

public class PercentSplit implements SplitStrategy {
    public Map<String, Double> computeShares(double total, List<String> ids, List<Double> percents) {
        double sumPct = percents.stream().mapToDouble(Double::doubleValue).sum();
        if (Math.abs(sumPct - 100.0) > 0.01)
            throw new IllegalArgumentException("Percents must sum to 100");
        Map<String, Double> shares = new LinkedHashMap<>();
        for (int i = 0; i < ids.size(); i++)
            shares.put(ids.get(i), round2(total * percents.get(i) / 100));
        return shares;
    }
}
```

**Each strategy validates its own inputs** — exact sum must equal
total; percents must sum to 100. **One place to fix; no leakage
to the service.**

## Chapter 6 — The balance trick

```java
public class ExpenseManager {
    private final Map<String, Map<String, Double>> balances = new HashMap<>();
    // balances.get(a).get(b) = how much A owes B (positive)

    public void addExpense(String description, double amount, String paidBy,
                           List<String> participants, SplitStrategy strategy,
                           List<Double> values) {
        requireUser(paidBy);
        for (String p : participants) requireUser(p);

        Map<String, Double> shares = strategy.computeShares(amount, participants, values);

        for (Map.Entry<String, Double> entry : shares.entrySet()) {
            String participant = entry.getKey();
            double share = entry.getValue();
            if (participant.equals(paidBy)) continue;   // payer doesn't owe themselves
            adjust(participant, paidBy, share);
        }
        expenses.add(new Expense("EXP" + (++cnt), description, amount, paidBy, shares));
    }

    private void adjust(String from, String to, double amount) {
        balances.get(from).merge(to, amount, Double::sum);
        balances.get(to).merge(from, -amount, Double::sum);   // symmetric!
    }
}
```

**The `adjust` is the magic.** Every update touches BOTH
directions. So:
- A owes B $100 → `balances[A][B] = 100`, `balances[B][A] = -100`.
- Then B owes A $30 → `balances[B][A] = -100 + 30 = -70`,
  `balances[A][B] = 100 - 30 = 70`.

**Net automatically.** `showBalances()` prints only positive
entries; the negative is the same fact viewed from the other side.

```java
public void showBalances() {
    for (String a : balances.keySet()) {
        for (Map.Entry<String, Double> e : balances.get(a).entrySet()) {
            if (e.getValue() > 0.001) {
                System.out.printf("%s owes %s: $%.2f%n",
                    name(a), name(e.getKey()), e.getValue());
            }
        }
    }
}
```

## Chapter 7 — Settle up

```java
public void settleUp(String from, String to, double amount) {
    adjust(from, to, -amount);  // paying reduces what 'from' owes 'to'
}
```

**A payment is just a negative expense.** Same `adjust` logic; no
new code path.

## Chapter 8 — Debt simplification (the famous extension)

Given a graph of pairwise debts, compute the **minimum number of
transactions** to settle:

```text
A owes B: 10        →   A owes C: 30
A owes C: 20        (resolves A→B and B→C in one)
B owes C: 10
```

**Algorithm**: compute each person's net balance (creditor /
debtor); repeatedly match biggest debtor with biggest creditor;
settle the smaller; repeat. **Greedy; not always minimum
(NP-hard generally) but close in practice.**

**Mention; don't necessarily implement** unless asked.

## Chapter 9 — Tests

| Scenario | Assertion |
|---|---|
| Dinner equal split | Bob and Charlie each owe Alice $100 |
| Exact split mismatch | Throws |
| Percent != 100 | Throws |
| Settle up | Reduces debt correctly |
| Mutual debts cancel | Net to zero or smaller |
| 1000 expenses | Balances accurate |

## Chapter 10 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Strategy for split kinds | New rules drop in | One interface |
| Net pairwise balances | Books stay tiny | Per-pair structure |
| Symmetric updates | Settle-up trivial | Easy to forget one direction |
| In-memory only | Simple | Lost on restart |

# Part III — Scaling to a Real Product

## Chapter 11 — Architecture at scale

```text
                            ┌──────────┐
   client ─▶ CDN ─▶ API LB ─▶│ API tier │
                            └────┬─────┘
                                  │
                                  ▼
                       ┌──────────────────┐
                       │ Expense service  │ sharded by group_id
                       └────┬─────────────┘
                            │ persists + emits event
              ┌─────────────┴────────────┐
              ▼                          ▼
     ┌─────────────────┐         ┌────────────────┐
     │ Expense DB      │         │ Kafka          │
     │ (append-mostly) │         │ expense-events │
     └─────────────────┘         └──────┬─────────┘
                                         │
                          ┌──────────────┴──────────────┐
                          ▼                              ▼
                  ┌──────────────────┐         ┌─────────────────┐
                  │ Balance projector│         │ Notification    │
                  │ (CQRS view)      │         │ worker          │
                  └────────┬─────────┘         └─────────────────┘
                            │
                            ▼
                  ┌────────────────────┐
                  │ Balance store      │
                  │ (KV: pair → $)     │
                  └────────────────────┘
```

### 11.1 The CQRS pattern

The LLD's nested map is fine. At scale, **expenses are the truth**
(append-only ledger), and **balances are a projection** built from
those events.

Two wins:
- **Recompute on demand.** Balance wrong? Replay the ledger.
- **Independent scale.** Balance reads are O(1) KV lookups; the
  ledger handles writes.

### 11.2 Multi-currency

An expense in EUR by users with USD home currency:
- **Store expenses in their native currency.**
- **Compute balances in each user's home currency.** A balance
  projector reads the FX rate at the time of the expense
  (snapshot in the event) and the user's home.

### 11.3 Read path

Per-pair balance in Redis, keyed by `min(a,b):max(a,b)`:
```text
balance:u1:u5 → +50.00   (the smaller-id user's perspective)
```
Friend-list summary computed from a roll-up view.

### 11.4 Debt simplification on demand

Greedy algorithm runs in milliseconds on any realistic group; no
need to precompute.

## Chapter 12 — Wrap-up

**What survives**: the Strategy pattern + symmetric balance
update. They become the projector's logic instead of inline.

## Chapter 13 — Revision card

<div class="revision" markdown="1">

**Revision card — Splitwise**

**LLD**
- **Strategy** for split kinds (Equal / Exact / Percent), each
  validates its own input.
- **Nested map** `balances[a][b] = a owes b`.
- **Symmetric updates** in both directions → debts net
  automatically.
- Settle-up = adjust in opposite direction.
- **Greedy debt simplification** at request time.

**Scale-up**
- **CQRS / event-sourcing.** Expenses = ledger; balances =
  projection.
- **Multi-currency**: store native; convert on read; FX snapshot
  in event.
- **Per-pair Redis cache**; invalidate on expense.

**Hard part**: symmetric balance updates ensure mutual debts
cancel.

</div>

## Chapter 14 — Elevator pitch

> *"Strategy for split kinds (Equal / Exact / Percent), each
> validating its own inputs. A nested-map balance store where
> every expense triggers a symmetric update (`balances[a][b] +=
> share` AND `balances[b][a] -= share`), so mutual debts cancel
> automatically. Settle-up is a negative expense. At scale,
> expenses become an append-only ledger; balances are a CQRS
> projection rebuildable from events. Multi-currency stores
> native + FX snapshot per event."*
