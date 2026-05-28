# Vending Machine

The other "state-machine" classic alongside the ATM. Vending Machine
interview answers split into two camps: full **State pattern** (one class per
state) or a clean **enum-driven state machine** inside one class. The repo
takes the second path — simpler, perfectly explainable. Both are
interview-acceptable; you'll be asked to argue your choice.

## Requirements

- **Display** items with codes + prices.
- **Accept coins** of valid denominations.
- **Select** an item by code; **dispense** if paid in full.
- **Return change**, refusing the sale if exact change can't be made.
- **Cancel** mid-transaction → refund inserted coins.
- **Restock** items; **load cash float** for change-making.

## The hard part

Two pieces:

1. **Transactions traverse a small state machine** (idle → has-money → item-
   selected → dispensing → idle).
2. **Change-making with limited coin float** — the canonical "I can't give you
   exact change" failure mode.

## Design

| Class | Role |
|---|---|
| `VendingMachine` | The orchestrator with the current state enum. |
| `VendingState` (enum) | `IDLE`, `HAS_MONEY`, `ITEM_SELECTED`, `DISPENSING`, `REFUNDING`. |
| `Inventory` | Map of code → slot; restock/dispense. |
| `Slot` | One item + a quantity. |
| `Item` | Code, name, price. |
| `PaymentStrategy` (+ `CoinPaymentStrategy`) | Accept coin, check funds, refund, commit. |
| `Transaction` | The per-purchase running totals. |
| `CashInventory` | Coin float; computes change plans. |
| `Coin`, `PaymentCheck`, `PaymentCheckStatus` | Value objects. |

<pre class="diagram">
   insertCoin()                       cancel()
        │                                 │
        ▼                                 ▼
   ┌────────┐  selectItem(code)   ┌──────────────┐
   │HAS_MONEY│ ───────────────▶  │ITEM_SELECTED │
   └────────┘                     └──────┬───────┘
        ▲                                │ attemptPurchase()
        │ refund / change                ▼
   ┌────────┐ ◀─────────────────  ┌────────────┐
   │  IDLE  │      end             │ DISPENSING │
   └────────┘                     └────────────┘
        ▲                                │
        │ end / refund                   │
        └────────────────────────────────┘
</pre>

## Pattern: enum-driven state machine + Strategy for payment

Each state in the enum represents a phase of one transaction. The machine
*method* (e.g. `selectItem(code)`) checks the current state, executes its
behavior, and updates the state.

```java
public synchronized void selectItem(String code) {
    if (!transactionLocked) { display("Insert coins first."); return; }
    Slot slot = inventory.getSlot(code);
    if (slot == null)        { display("Invalid item code."); return; }
    selectedCode = code;
    state = VendingState.ITEM_SELECTED;
    attemptPurchase();
}
```

Compared to a full State-pattern class hierarchy, this stays in one file and
is easy to read at the cost of having "what's legal here?" implied by the
guards. For an interview, either is fine; **just defend your choice**:

- **Enum-state:** "It's a small machine and the state guards are obvious; one
  class is easier to read."
- **Full State pattern:** "Easier to extend, each state class encapsulates its
  rules — see the ATM chapter."

Payment is a separate axis — **`PaymentStrategy`** lets us add card / NFC /
mobile-wallet payments without changing the machine.

## The interesting bit: change-making with a limited float

A vending machine's `CashInventory` doesn't have infinite coins of each
denomination. The challenge is **return the change in coins we actually have**.

```java
PaymentCheck check = paymentStrategy.check(price);
if (check.getStatus() == NO_CHANGE) {
    display("Unable to make change. Refunding: $" + check.getInsertedAmount());
    paymentStrategy.refund();
    endTransaction();
    return;
}
```

The greedy "largest-coin-first" works for canonical denominations (1, 5, 10,
25 cents). It can fail for irregular ones (e.g., 1, 3, 4 → make 6 → greedy
gives 4+1+1, optimal is 3+3). Production vending uses dynamic programming or
constrained search.

A second nuance: **count the coins the customer is paying with** as part of
your float. If they pay with a 25¢ coin and we need to give back two 10¢ +
five 1¢, we can also dispense their 25¢ back if that helps. The repo's
`cashInventory.computeChangeWithExtra(change, insertedCoins)` does exactly
this.

## The rollback path (interview gold)

Real-world thinking: dispensing the item is a physical action; what if
something jams *after* we debited the payment? The repo's `attemptPurchase`
rolls back on failure:

```java
try {
    slot.dispenseOne();
    itemDispensed = true;
    paymentStrategy.commit(check);
} catch (RuntimeException ex) {
    if (itemDispensed) slot.restock(1);
    paymentStrategy.refund();
    display("Transaction failed. Refunding $" + check.getInsertedAmount());
    endTransaction();
    return;
}
```

That `if (itemDispensed)` is the **compensating action** — exactly the same
shape as the Sagas in the HLD chapters. Naming it out loud in an interview is
worth a beat ("this is local compensation; in a distributed version it
becomes a Saga").

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Enum-state machine | Compact, readable | Guards baked into methods, less "open for extension" |
| Strategy for payment | New tender types drop in | One more interface |
| Local rollback on dispense | Money-correct | Adds a few lines per state |

<div class="revision" markdown="1">

**Revision card — Vending Machine**

- A small **state machine**: IDLE → HAS_MONEY → ITEM_SELECTED → DISPENSING →
  IDLE (with REFUNDING side-state).
- **PaymentStrategy** isolates how money arrives.
- **Change-making is the interesting algorithm**; greedy works only for
  canonical denominations.
- **Compensating refund** on dispense failure = local Saga.
- Two acceptable designs (enum state vs class-per-state); pick one and
  defend it.

</div>
