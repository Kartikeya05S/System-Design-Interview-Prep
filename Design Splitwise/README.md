# Splitwise (Expense Sharing)

Track shared expenses among a group and keep a running tally of who owes whom.

## The interview points
- **Strategy pattern** for how a bill is divided: `EqualSplit`, `ExactSplit`, `PercentSplit` all implement `SplitStrategy`. Adding a new split type = one new class, no changes elsewhere (Open/Closed).
- **Balance bookkeeping** — the actual hard part. Balances are stored as a nested map `balances[a][b] = how much a owes b`, updated in both directions so the sheet always stays *net* (no double-counting when debts flow both ways).

## Model
| Class | Role |
|---|---|
| `User` | a person |
| `SplitStrategy` + `EqualSplit`/`ExactSplit`/`PercentSplit` | compute each participant's share |
| `Expense` | one recorded bill (payer + per-user shares) |
| `ExpenseManager` | records expenses, maintains balances, settles up |

## Flow
`addExpense(payer, amount, participants, strategy, values)`:
1. strategy computes `userId -> share`
2. every participant (except the payer) now owes their share **to the payer**
3. balances updated net in both directions

`settleUp(from, to, amount)` records a real payment that reduces a debt.

## Run
```bash
javac *.java && java SplitwiseDemo
```

## Natural extensions (mention, don't over-build)
- **Debt simplification**: minimize the number of transactions (greedy: repeatedly match the biggest creditor with the biggest debtor).
- Groups, expense categories, multiple currencies, persistence.
