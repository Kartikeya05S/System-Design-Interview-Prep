<div class="title-page">
<div class="title">Vending Machine</div>
<div class="subtitle">A Complete System Design — LLD + Scaling to an IoT Fleet</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

Vending Machine is the **other state-machine classic** alongside
the ATM. The interview answer splits into two camps: full **State
pattern** (one class per state) or a clean **enum-driven state
machine**. The repo takes the second path — simpler, perfectly
explainable. Both are interview-acceptable; defend your choice.

# Part I — The Problem

## Chapter 1 — What a vending machine does

```text
1. Customer arrives; machine shows items + prices.
2. Customer inserts coins (or bills); inserted amount displays.
3. Customer selects an item by code (e.g., "B2").
4. Machine checks: enough money? item in stock? can make change?
5. If yes: dispense item; return change.
6. If no: refund inserted coins.
7. Allow customer to cancel mid-transaction → refund.
8. Restocker can refill items + load cash float.
```

Six core scenarios. The interview's hard parts:

- **State machine** with timed transitions (IDLE → HAS_MONEY →
  ITEM_SELECTED → DISPENSING → IDLE).
- **Change-making** when cash float is limited.
- **Rollback** on dispense failure.

## Chapter 2 — Requirements

### Functional
- Display items + prices.
- Accept coins (multiple denominations).
- Select items by code.
- Dispense + return change.
- Cancel/refund mid-transaction.
- Restock + load cash float.

### Non-functional
- **State transitions are atomic** (no half-completed
  transactions).
- **Money correctness**: never charge without dispensing; never
  dispense without charging.
- **Compensating refund** on hardware failure during dispense.

### Out of scope
- Card / NFC payment (mentioned as Strategy extension).
- Remote management.
- Customer accounts.

## Chapter 3 — One sentence

> *"A vending machine with a five-state enum-driven state machine,
> Strategy-pattern payment, atomic transitions, and a compensating
> refund on dispense failure."*

# Part II — Low-Level Design

## Chapter 4 — The six-step playbook

1. **Scope.** Single machine. State machine + change-making.
2. **Nouns.** `VendingMachine`, `VendingState` (enum),
   `Inventory`, `Slot`, `Item`, `CashInventory`, `Coin`,
   `PaymentStrategy`, `Transaction`, `PaymentCheck`.
3. **Behaviors.** `insertCoin`, `selectItem`, `cancel`, `restock`,
   `loadCash`.
4. **Pattern.** **Enum state machine + Strategy for payment**.
5. **API.** Above + `displayItems`.
6. **Hard part.** Atomic state transitions + change-making with
   rollback.

## Chapter 5 — The class diagram

```text
                ┌──────────────────────┐
                │ VendingMachine       │
                │  inventory            │
                │  paymentStrategy      │
                │  state: VendingState  │
                │  transactionLocked    │
                │  selectedCode         │
                │  ─────────            │
                │  insertCoin(coin)     │
                │  selectItem(code)     │
                │  cancelTransaction()  │
                │  restockItem          │
                │  loadCash             │
                │  displayItems         │
                └────┬─────────────────┘
                     │
        ┌────────────┼──────────────┐
        ▼            ▼              ▼
   ┌─────────┐  ┌──────────────┐  ┌──────────────┐
   │Inventory│  │PaymentStrategy│  │ VendingState │
   │ slots: M│  │  acceptCoin   │  │ enum: IDLE / │
   │ restock │  │  check(price) │  │ HAS_MONEY /   │
   │ get     │  │  commit       │  │ ITEM_SELECTED/│
   └────┬────┘  │  refund       │  │ DISPENSING /  │
        │       │  begin        │  │ REFUNDING     │
        ▼       └──┬───────────┘  └───────────────┘
   ┌────────┐      │
   │ Slot   │      ▼
   │ item   │  ┌────────────────┐
   │ qty    │  │ CoinPayment     │
   │ dispense│  │ Strategy        │
   └────────┘  │ + Transaction   │
               │ + CashInventory │
               └────────────────┘
```

**Reading the diagram.** Three independent axes:

- **State**: where in the transaction we are.
- **Payment**: how money is collected (Strategy — cash, card, NFC).
- **Inventory**: what's stocked.

The machine orchestrates them.

## Chapter 6 — The enum state machine

```java
public enum VendingState {
    IDLE,             // ready for next customer
    HAS_MONEY,        // money inserted, no item selected
    ITEM_SELECTED,    // item picked, validating
    DISPENSING,       // physically dispensing
    REFUNDING         // returning coins
}
```

**Transitions** happen in the machine's methods:

```text
IDLE ─ insertCoin → HAS_MONEY
HAS_MONEY ─ selectItem → ITEM_SELECTED
                       ─ insertCoin → HAS_MONEY (stay; add money)
ITEM_SELECTED ─ check OK → DISPENSING ─ done → IDLE
              ─ check FAIL → REFUNDING → IDLE
HAS_MONEY / ITEM_SELECTED ─ cancel → REFUNDING → IDLE
```

**Why enum, not Strategy/State classes?** For 5 states with mostly
"insert coin extends inserted amount" / "select sets selected
code" logic, **a single class with `switch(state)` is more
readable**. The full State pattern (one class per state) shines
when each state has many distinct responses — like the ATM where
each state allows totally different operations.

For Vending, defend the choice: *"the state guards are obvious; a
single class is easier to follow than 5 small classes."*

## Chapter 7 — Code walkthrough

### 7.1 `insertCoin`

```java
public synchronized void insertCoin(Coin coin) {
    if (!transactionLocked) {
        startTransaction();
    }
    if (state == VendingState.DISPENSING || state == VendingState.REFUNDING) {
        display("Please wait, transaction in progress.");
        return;
    }
    paymentStrategy.acceptCoin(coin);
    state = VendingState.HAS_MONEY;
    display("Inserted $" + coin.getValue()
          + ". Total: $" + paymentStrategy.getInsertedAmount());
}
```

**Notice the lazy transaction start** — first coin starts it.

### 7.2 `selectItem`

```java
public synchronized void selectItem(String code) {
    if (!transactionLocked) {
        display("Insert coins first.");
        return;
    }
    Slot slot = inventory.getSlot(code);
    if (slot == null) {
        display("Invalid item code: " + code);
        return;
    }
    selectedCode = code;
    state = VendingState.ITEM_SELECTED;
    display("Selected: " + slot.getItem().getName());
    attemptPurchase();
}
```

**Single-shot validation**: validate the code, then transition,
then attempt the purchase.

### 7.3 `attemptPurchase` (the hot path)

```java
private void attemptPurchase() {
    Slot slot = inventory.getSlot(selectedCode);
    if (slot == null || slot.isEmpty()) {
        display("Item out of stock.");
        return;
    }

    int price = slot.getItem().getPrice();
    PaymentCheck check = paymentStrategy.check(price);
    if (check.getStatus() == INSUFFICIENT_FUNDS) {
        display("Insert $" + (price - check.getInsertedAmount()) + " more.");
        return;
    }
    if (check.getStatus() == NO_CHANGE) {
        display("Cannot make change. Refunding.");
        paymentStrategy.refund();
        endTransaction();
        return;
    }

    int change = check.getChangeAmount();
    state = VendingState.DISPENSING;
    display("Processing purchase...");

    boolean dispensed = false;
    try {
        slot.dispenseOne();
        dispensed = true;
        paymentStrategy.commit(check);
    } catch (RuntimeException ex) {
        if (dispensed) slot.restock(1);              // compensate
        paymentStrategy.refund();
        display("Transaction failed. Refunding.");
        endTransaction();
        return;
    }

    display("Dispensed: " + slot.getItem().getName());
    if (change > 0) display("Change returned: $" + change);
    endTransaction();
}
```

**The compensating action** is the gem here:

```text
if (dispensed) slot.restock(1);
paymentStrategy.refund();
```

If `slot.dispenseOne()` succeeds but `paymentStrategy.commit()`
fails (rare hardware glitch), **we restock the item** to undo the
dispense. The state stays correct.

This is the **same Saga pattern** that distributed systems use —
local compensating actions instead of distributed transactions.

### 7.4 Change-making

The hard algorithm. With **canonical denominations** (1, 5, 10,
25 cents), greedy works:

```java
public List<Coin> makeChange(int amount) {
    List<Coin> change = new ArrayList<>();
    for (Coin coin : Coin.descendingByValue()) {
        while (amount >= coin.getValue() && cashInventory.has(coin)) {
            change.add(coin);
            cashInventory.remove(coin);
            amount -= coin.getValue();
        }
    }
    return amount == 0 ? change : null;   // null = couldn't make change
}
```

**For non-canonical denominations** (1, 3, 4 → make 6 → greedy
gives 4+1+1, optimal is 3+3), use dynamic programming. Production
machines use DP or constraint search.

**Counting the customer's coins as part of the float**: if they
pay with a quarter and we need change, we can return their quarter
+ less. The repo's `computeChangeWithExtra` does this.

## Chapter 8 — Concurrency

Real vending is **single-user at a time** — no concurrency. But:

- The machine's methods are still `synchronized` because the
  hardware events (coin insertion, button press) may be
  asynchronous from the controller's perspective.
- Restocking happens **between customer transactions**; we lock
  appropriately.

## Chapter 9 — Tests

| Scenario | Assertion |
|---|---|
| Insert + select + sufficient | Item dispenses; change returned |
| Insufficient funds | Prompt for more |
| Out of stock | Reject; refund |
| Cancel mid-flight | Refund coins; state → IDLE |
| Dispense fails | Slot restocked; refund |
| Insufficient change | Refund without dispensing |

## Chapter 10 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Enum state machine | Compact, readable | Implicit transitions vs class-per-state |
| Strategy for payment | New tenders drop in | One interface |
| Compensating refund | Money-correct | Few extra lines per state |
| Greedy change-making | Fast | Only works for canonical denominations |

# Part III — Scaling to an IoT Fleet

## Chapter 11 — From one machine to 100K

One machine is a state machine; a vending company is **100,000
machines** phoning home with inventory, sales, faults — a
**connected IoT fleet** with cloud-side optimization.

### 11.1 Architecture

```text
   machine ──MQTT──▶ ┌───────────────┐  ┌──────────────┐
                     │ Device gateway│─▶│ Kafka events │
                     └───────────────┘  └──────┬───────┘
                                                │
              ┌──────────────────┬──────────────┴──────────┬─────────┐
              ▼                  ▼                          ▼         ▼
       ┌────────────┐    ┌────────────────┐       ┌──────────────┐ ┌──────────┐
       │ Inventory  │    │ Fault detector │       │ Sales mart   │ │ Routing  │
       │ projection │    │ + alerts       │       │ (warehouse)  │ │ planner  │
       └────────────┘    └────────────────┘       └──────────────┘ └──────────┘
```

**Each machine runs the LLD**. The cloud is event-driven on top.

### 11.2 The interesting twist: edge consistency

Machines disconnect. When they reconnect, they need to:
- **Replay** their pending events in order.
- **Reconcile** local state with cloud's expected state.
- **Pull** any commands queued for them.

The clean model: **events with monotonic per-device sequence
numbers**. The cloud accepts them in any order, sorts on `(deviceId,
seq)`, and the projection is **idempotent under reorder**.

```text
SaleEvent       { device, seq, sku, qty, price, ts }
RestockEvent    { device, seq, sku, qty, by, ts }
FaultEvent      { device, seq, code, severity, ts }
Heartbeat       { device, seq, on_hand_snapshot, cash_float, ts }
```

The **heartbeat snapshot** is the safety net — if events are lost,
the next heartbeat re-establishes ground truth.

### 11.3 Predictive restocking

A consumer trains a tiny per-machine model on sales history;
emits "needs restock by X" predictions. The routing planner
consumes these + driver schedules to plan optimal routes.

## Chapter 12 — Wrap-up

**What survives**: the in-machine state machine, payment strategy,
change-making. The cloud is a **pure event consumer** layered on
top.

## Chapter 13 — Revision card

<div class="revision" markdown="1">

**Revision card — Vending Machine**

**LLD**
- **Enum state machine**: IDLE → HAS_MONEY → ITEM_SELECTED →
  DISPENSING → IDLE (REFUNDING side-state).
- **PaymentStrategy** isolates how money is collected.
- **Greedy change-making** (canonical denominations); DP for
  non-canonical.
- **Compensating refund** if dispense fails (local Saga).

**Scale-up (IoT fleet)**
- MQTT → Kafka → projections.
- Per-device sequence numbers for idempotent reorder.
- Heartbeat snapshots as ground truth.
- Predictive restocking; routing planner.

**Hard parts**: state transitions + change-making + rollback.

</div>

## Chapter 14 — Elevator pitch

> *"Five-state enum-driven state machine governs the transaction
> flow; PaymentStrategy isolates how money is collected; greedy
> change-making with the cash float; compensating refund if
> the dispense fails. At fleet scale, each machine runs this
> kernel unchanged; events flow over MQTT to Kafka; per-device
> sequence numbers make ingest idempotent; heartbeat snapshots
> are the ground truth."*
