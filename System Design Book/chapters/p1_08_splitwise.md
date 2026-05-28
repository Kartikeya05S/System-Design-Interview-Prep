# Splitwise

A favourite of product-company LLD rounds. Splitwise is **Strategy + bookkeeping**
— a clean pattern for the three "split kinds", and a clever data model for
balances that nets debts in both directions so the books never bloat.

## Requirements

- Add **users**.
- Record **expenses**: who paid, how much, who shares the cost.
- Three **split kinds**: equal among all, exact (per-person amounts), percent.
- Track **balances**: who owes whom how much.
- **Settle up** a debt with a direct payment.
- Show **balances**, all or per user.

## The hard part

The balances need to **net automatically** — if A owes B $100 and a new
expense makes B owe A $30, the result should be a single "A owes B $70",
not two opposing entries that accumulate forever.

## Design

| Class | Role |
|---|---|
| `User` | Person with id + name. |
| `SplitStrategy` interface | `computeShares(amount, participants, values)` — returns userId → share. |
| `EqualSplit`, `ExactSplit`, `PercentSplit` | Three concrete strategies. |
| `Expense` | One record: payer, amount, the computed shares. |
| `ExpenseManager` | Service: adds expenses, maintains balances, settles, queries. |

<pre class="diagram">
   ExpenseManager
     ├── users:      Map<id, User>
     ├── expenses:   List<Expense>
     └── balances:   Map<id, Map<id, double>>      // balances[a][b] = how much a owes b
                                                    // updated symmetrically:
                                                    //   balances[a][b] += x
                                                    //   balances[b][a] -= x
</pre>

## Pattern: Strategy for split kinds

Three rules of splitting; one interface:

```java
interface SplitStrategy {
    Map<String, Double> computeShares(
            double totalAmount, List<String> participantIds, List<Double> values);
}
```

Each strategy:

- **EqualSplit** — `total / n`, with last participant absorbing any rounding
  remainder.
- **ExactSplit** — `values` is per-person exact amounts; sum must equal total.
- **PercentSplit** — `values` is per-person percents; sum must equal 100.

Adding a "weighted by shares" mode is one new class. Validation lives in the
strategy (each one checks its own invariants).

## The bookkeeping trick

`balances[a][b]` stores **how much `a` owes `b`** (positive). When an expense
makes A owe B $30:

```java
balances[A][B] += 30;
balances[B][A] -= 30;
```

Always update in both directions. The result is **net** automatically:

```text
Step 1: dinner $300 split equally, Alice paid
   Bob   owes Alice  100
   Charlie owes Alice 100

Step 2: hotel $200 split among all 3, Charlie paid
   Alice owes Charlie 50
   Bob   owes Charlie 50

Net:
   Bob   owes Alice  100  (unchanged)
   Bob   owes Charlie 50
   Alice owes Charlie 50  (since Charlie's part already settled, this
                            doesn't cancel directly — it stays)
```

Listing balances scans the matrix and only prints positive entries. Negative
entries are the same fact from the other side, so we don't print them twice.

## Settling up

```java
public void settleUp(String from, String to, double amount) {
    adjust(from, to, -amount);   // paying reduces what 'from' owes 'to'
}
```

A real payment is just *another debt-adjustment* (in the opposite direction).
The same symmetric update logic handles it.

## Debt simplification (the famous extension)

Splitwise's own feature: given a graph of pairwise debts, compute the
**minimum number of transactions** to settle everyone.

```text
Before:           After (one solution):
A → B : 10        A → C : 30
A → C : 20
```

The clean algorithm:

1. Compute each person's **net balance** (positive = creditor, negative =
   debtor).
2. Repeatedly match the biggest debtor with the biggest creditor; settle the
   smaller of the two amounts; remove or update.
3. Stop when everyone is zero.

It's a greedy approach — not always globally minimum-transactions (that's
NP-hard in general), but very close in practice and what Splitwise actually
ships. **Mention it; don't necessarily implement it** unless asked.

## What "10/10 simple" leaves out

- **Groups** (a "Roommates" group with its own member list). Easy to add: a
  `Group` holds a member list and its own expense list; balances per group.
- **Currency conversion.** Add a `currency` to `Expense`; convert on add.
- **Persistence.** Plug the service into a real DB.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Strategy for split kinds | New rules drop in, each validates itself | One interface |
| Net pairwise balances | Books stay tiny; query is trivial | Per-pair structure, not per-expense audit |
| Symmetric updates | Settle-up is "negative expense" | Easy to forget one direction (don't) |

<div class="revision" markdown="1">

**Revision card — Splitwise**

- **Strategy** for split kinds: Equal / Exact / Percent (each validates its
  own inputs).
- Balances are a **nested map**: `balances[a][b] = a owes b`. Updates are
  **symmetric** in both directions.
- Settle-up = a debt adjustment in the opposite direction.
- Debt simplification: greedy max-creditor × max-debtor matching.
- Mention groups and currency as extensions; keep the core small.

</div>
