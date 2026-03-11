# Vending Machine - Architecture Documentation

## Table of Contents
1. [Overview](#overview)
2. [Core Components](#core-components)
3. [Design Patterns](#design-patterns)
4. [Key Flows](#key-flows)
5. [State Management](#state-management)
6. [Atomicity & Concurrency](#atomicity--concurrency)
7. [Extensibility](#extensibility)
8. [Class Relationships](#class-relationships)
9. [Sequence Diagrams](#sequence-diagrams)
10. [Design Decisions](#design-decisions)
11. [Trade-offs](#trade-offs)

---

## Overview

A coin-based vending machine system that demonstrates:
- **Single Responsibility Principle**: Each class has one clear purpose
- **Strategy Pattern**: Payment methods abstracted for future extensions
- **Atomic Transactions**: Purchase either completes fully or refunds completely
- **Concurrency Control**: One transaction at a time using synchronized methods
- **State Machine**: Clear state transitions (IDLE → HAS_MONEY → ITEM_SELECTED → DISPENSING)

---

## Core Components

### 1. Value Objects & Enums

#### `Coin` (Enum)
```
Supported denominations: ONE($1), FIVE($5), TEN($10)
- getValue(): int
```
**Purpose**: Type-safe coin representation with fixed values.

#### `VendingState` (Enum)
```
States: IDLE, HAS_MONEY, ITEM_SELECTED, DISPENSING, REFUNDING
```
**Purpose**: Tracks current transaction state for intermediate feedback.

#### `PaymentCheckStatus` (Enum)
```
Statuses: OK, INSUFFICIENT_FUNDS, NO_CHANGE
```
**Purpose**: Encodes payment validation outcome.

#### `Item` (Value Object)
```
- code: String (e.g., "A1")
- name: String (e.g., "Chips")
- price: int
```
**Purpose**: Immutable product definition.

---

### 2. Domain Model

#### `Slot`
```
- item: Item
- quantity: int
- isEmpty(): boolean
- restock(units: int): void
- dispenseOne(): void (throws if empty)
```
**Purpose**: Manages stock for a single item. Throws exception on invalid dispense for atomicity rollback.

#### `Inventory`
```
- slots: Map<String, Slot>
- addNewItem(item, quantity): void
- restock(code, quantity): void
- getSlot(code): Slot
```
**Purpose**: Registry of all item slots. Enforces add vs. restock separation.

#### `Transaction`
```
- insertedCoins: EnumMap<Coin, Integer>
- insertedAmount: int
- addCoin(coin): void
- clear(): void
```
**Purpose**: Holds user's inserted coins for current transaction. Reset on start/end.

---

### 3. Payment Layer (Strategy Pattern)

#### `PaymentStrategy` (Interface)
```
- begin(): void
- acceptCoin(coin): void
- getInsertedAmount(): int
- check(price): PaymentCheck
- commit(check): void
- refund(): void
```
**Purpose**: Abstraction for payment methods. Enables future digital payment plugins.

#### `CoinPaymentStrategy` (Implementation)
```
- cashInventory: CashInventory
- transaction: Transaction
```
**Flow**:
1. `acceptCoin()` → stores in `Transaction`
2. `check(price)` → validates funds and computes change plan
3. `commit(check)` → applies cash movements atomically
4. `refund()` → returns inserted coins (no-op for coins, but needed for digital payments)

#### `PaymentCheck` (Result Object)
```
- status: PaymentCheckStatus
- insertedAmount: int
- changeAmount: int
- changePlan: Map<Coin, Integer>
```
**Purpose**: Encapsulates validation result. Pre-computes exact change plan so commit uses same breakdown.

#### `CashInventory`
```
- coinCounts: EnumMap<Coin, Integer>
- addCoin(coin): void
- addCoins(coins): void
- removeCoins(coins): void
- computeChange(amount): Map<Coin, Integer>
- computeChangeWithExtra(amount, extra): Map<Coin, Integer>
```
**Purpose**: Manages coin float and change-making logic.
**Algorithm**: Greedy (largest denomination first). Returns `null` if exact change impossible.

---

### 4. Orchestrator

#### `VendingMachine`
```
- inventory: Inventory
- paymentStrategy: PaymentStrategy
- state: VendingState
- transactionLocked: boolean
- selectedCode: String
```

**Public APIs**:
- `addNewItem(item, quantity)` → Admin operation
- `restockItem(code, quantity)` → Admin operation
- `loadCash(coin, count)` → Admin operation (only for coin strategy)
- `displayItems()` → User operation
- `insertCoin(coin)` → User operation (starts transaction if idle)
- `selectItem(code)` → User operation (triggers purchase attempt)
- `cancelTransaction()` → User operation (refunds and resets)

**Responsibilities**:
- State transitions
- Lock management (one transaction at a time)
- Atomic purchase orchestration
- Rollback on failure

---

## Design Patterns

### 1. Strategy Pattern
**Where**: `PaymentStrategy`, `CoinPaymentStrategy`
**Why**: Allows adding digital payments (UPI, card) without changing `VendingMachine`.

### 2. State Pattern (Implicit)
**Where**: `VendingState` enum + state transitions in `VendingMachine`
**Why**: Clear intermediate states for user feedback and validation.

### 3. Template Method (Implicit)
**Where**: `attemptPurchase()` follows fixed steps
```
1. Validate selection → 2. Check payment → 3. Dispense item → 4. Commit payment → 5. Rollback on failure
```

### 4. Immutable Objects
**Where**: `Item`, `PaymentCheck`
**Why**: Prevents accidental mutation during multi-step transactions.

### 5. Fail-Fast Design
**Where**: `Slot.dispenseOne()` throws exception if empty
**Why**: Forces caller to handle atomicity with try-catch and rollback.

---

## Key Flows

### Flow 1: Successful Purchase with Change

```
User → insertCoin($5)
     → insertCoin($5)
     → selectItem("A1")  [price=$6]

Machine:
  1. paymentStrategy.check(6)
     → CoinPaymentStrategy validates:
        - Inserted: $10
        - Change: $4
        - Can make change? YES → {ONE=4}
     → Returns PaymentCheck(OK, 10, 4, {ONE=4})
  
  2. slot.dispenseOne()
     → Decrements quantity
  
  3. paymentStrategy.commit(check)
     → cashInventory.addCoins({FIVE=2})
     → cashInventory.removeCoins({ONE=4})
  
  4. Display: "Dispensed: Chips, Change: $4"
  5. endTransaction()
```

### Flow 2: Insufficient Change (Rollback)

```
User → insertCoin($10) → selectItem("A1") [price=$6]

Machine:
  1. paymentStrategy.check(6)
     → Change needed: $4
     → cashInventory only has {TEN=1}
     → Cannot make change
     → Returns PaymentCheck(NO_CHANGE, 10, 4, null)
  
  2. Display: "Unable to make change. Refunding: $10"
  3. paymentStrategy.refund()
  4. endTransaction()
```

### Flow 3: Dispense Failure (Atomicity Rollback)

```
User → insertCoin($10) → selectItem("A1")

Machine:
  1. paymentStrategy.check(6) → OK
  2. slot.dispenseOne()
     → SUCCESS (item dispensed)
  3. paymentStrategy.commit(check)
     → cashInventory.addCoins({TEN=1})
     → cashInventory.removeCoins({ONE=4})
     → EXCEPTION thrown (e.g., hardware failure)
  
  4. Catch block:
     → slot.restock(1)  // Restore item
     → paymentStrategy.refund() // Implicit rollback
     → Display: "Transaction failed. Refunding: $10"
  5. endTransaction()
```

### Flow 4: Cancel Transaction

```
User → insertCoin($5) → cancelTransaction()

Machine:
  1. state = REFUNDING
  2. Display: "Transaction cancelled. Refunding: $5"
  3. endTransaction() → resets transaction
```

---

## State Management

### State Transition Diagram

```
       ┌──────┐
       │ IDLE │◄────────────────┐
       └──┬───┘                 │
          │ insertCoin()        │
          ▼                     │
    ┌───────────┐               │
    │ HAS_MONEY │               │
    └─────┬─────┘               │
          │ selectItem()        │
          ▼                     │
  ┌──────────────┐              │
  │ITEM_SELECTED │              │
  └──────┬───────┘              │
         │ attemptPurchase()    │
         ▼                      │
   ┌───────────┐                │
   │DISPENSING │────────────────┤
   └───────────┘                │
         │                      │
         └──────────────────────┘
              endTransaction()

   ┌───────────┐
   │ REFUNDING │──────────────────┐
   └───────────┘                  │
         ▲                        │
         │ cancelTransaction()    │
         └────────────────────────┘
              endTransaction()
```

### State Guards

- **IDLE**: Can accept coins, cannot select items
- **HAS_MONEY**: Can accept more coins, can select items, can cancel
- **ITEM_SELECTED**: Automatically triggers purchase attempt
- **DISPENSING/REFUNDING**: Locked, rejects new inputs

---

## Atomicity & Concurrency

### Atomicity Guarantee

**Definition**: A purchase either:
- Dispenses item + correct change, OR
- Refunds all inserted money

**Implementation**:
1. **Validate first** (`PaymentCheck`)
2. **Dispense item** (reversible via `restock()`)
3. **Commit payment** (reversible via rollback logic)
4. **On any exception** → rollback and refund

### Concurrency Control

**Requirement**: Only one transaction at a time.

**Implementation**:
- All public methods in `VendingMachine` are `synchronized`
- `transactionLocked` flag prevents overlapping transactions
- Single-threaded payment/inventory updates

**Alternative (Not Used)**: For multi-transaction support, would need:
- `ConcurrentHashMap` for `coinCounts`
- `ReentrantLock` per slot for inventory
- Transaction IDs and optimistic locking

---

## Extensibility

### Adding Digital Payment

**Step 1**: Implement `PaymentStrategy`

```java
public class UPIPaymentStrategy implements PaymentStrategy {
    private int collectedAmount;
    private String transactionId;
    
    @Override
    public void begin() {
        collectedAmount = 0;
        transactionId = null;
    }
    
    public void scanQR(int amount) {
        // Simulate UPI payment
        collectedAmount = amount;
        transactionId = UUID.randomUUID().toString();
    }
    
    @Override
    public PaymentCheck check(int price) {
        if (collectedAmount < price) {
            return PaymentCheck.insufficientFunds(collectedAmount);
        }
        int change = collectedAmount - price;
        // Digital payment: instant refund, no coin planning needed
        return PaymentCheck.ok(collectedAmount, change, null);
    }
    
    @Override
    public void commit(PaymentCheck check) {
        // Confirm payment with payment gateway
        if (check.getChangeAmount() > 0) {
            // Initiate digital refund
        }
    }
    
    @Override
    public void refund() {
        // Reverse full transaction
    }
}
```

**Step 2**: Inject into `VendingMachine`

```java
PaymentStrategy upiPayment = new UPIPaymentStrategy();
VendingMachine machine = new VendingMachine(inventory, upiPayment);
```

**Step 3**: Add new user API

```java
public synchronized void payWithUPI(int amount) {
    if (!transactionLocked) {
        startTransaction();
    }
    ((UPIPaymentStrategy) paymentStrategy).scanQR(amount);
    state = VendingState.HAS_MONEY;
}
```

**Zero changes** to:
- `Inventory`, `Slot`, `Item`
- Core `attemptPurchase()` logic
- Atomicity/rollback flow

---

### Adding Item Categories

**Add**: `Category` enum and `item.getCategory()`

**Update**: `displayItems()` to filter by category

**Impact**: Minimal (only display logic)

---

### Adding Transaction History

**Add**: `TransactionLog` class

**Update**: `endTransaction()` to log success/failure

**Impact**: Zero to core purchase flow

---

## Class Relationships

```
┌─────────────────┐
│ VendingMachine  │
│   (Orchestrator)│
└────┬────────┬───┘
     │        │
     │        └─────────────┐
     │                      │
     ▼                      ▼
┌──────────┐         ┌──────────────┐
│Inventory │         │PaymentStrategy│◄─── Interface
└────┬─────┘         └──────▲───────┘
     │                      │
     │                      │ implements
     ▼                      │
┌────────┐           ┌──────────────────────┐
│  Slot  │           │CoinPaymentStrategy   │
└────┬───┘           └─────┬────────────┬───┘
     │                     │            │
     │                     │            │
     ▼                     ▼            ▼
┌────────┐         ┌──────────────┐ ┌────────────┐
│  Item  │         │CashInventory │ │Transaction │
└────────┘         └──────────────┘ └────────────┘
                          │
                          │ returns
                          ▼
                   ┌──────────────┐
                   │PaymentCheck  │
                   └──────────────┘
```

**Key Dependencies**:
- `VendingMachine` → `Inventory`, `PaymentStrategy`
- `CoinPaymentStrategy` → `CashInventory`, `Transaction`
- `Inventory` → `Slot` → `Item`
- All dependencies are injected or composed (no static coupling)

---

## Sequence Diagrams

### Successful Purchase Flow

```
User    VendingMachine    PaymentStrategy    Inventory    Slot    CashInventory
 |            |                  |               |         |            |
 |─insertCoin($5)               |               |         |            |
 |            |──begin()────────►|               |         |            |
 |            |──acceptCoin($5)─►|               |         |            |
 |            |                  |               |         |            |
 |─insertCoin($5)               |               |         |            |
 |            |──acceptCoin($5)─►|               |         |            |
 |            |                  |               |         |            |
 |─selectItem("A1")             |               |         |            |
 |            |                  |               |         |            |
 |            |──check(6)───────►|               |         |            |
 |            |                  |─────────────────────────────────────►|
 |            |                  |          computeChangeWithExtra($4) |
 |            |◄─PaymentCheck(OK)◄─────────────────────────────────────|
 |            |                  |               |         |            |
 |            |──────────────getSlot("A1")──────►|         |            |
 |            |◄─────────────────Slot────────────|         |            |
 |            |                  |               |         |            |
 |            |──────────────────────────────────────────►dispenseOne()|
 |            |                  |               |         |            |
 |            |──commit(check)──►|               |         |            |
 |            |                  |────────────────────────────addCoins()►|
 |            |                  |────────────────────────removeCoins()►|
 |            |                  |               |         |            |
 |◄──"Dispensed: Chips"         |               |         |            |
 |◄──"Change: $4"               |               |         |            |
 |            |                  |               |         |            |
```

### Insufficient Change Flow

```
User    VendingMachine    PaymentStrategy    CashInventory
 |            |                  |                  |
 |─insertCoin($10)              |                  |
 |            |──acceptCoin($10)►|                  |
 |            |                  |                  |
 |─selectItem("A1") [$6]        |                  |
 |            |──check(6)───────►|                  |
 |            |                  |──────────────────►|
 |            |                  | computeChange($4)|
 |            |                  |◄──────null───────|
 |            |◄─PaymentCheck(NO_CHANGE)           |
 |            |                  |                  |
 |            |──refund()───────►|                  |
 |◄──"Unable to make change"    |                  |
 |◄──"Refunding: $10"           |                  |
 |            |                  |                  |
```

---

## Design Decisions

### 1. Why `PaymentStrategy` instead of direct `CashInventory`?

**Decision**: Abstract payment into strategy pattern.

**Rationale**:
- Future-proof for digital payments
- Separates payment logic from vending logic
- Each payment type can have its own validation rules

**Trade-off**: Extra layer of indirection for current coin-only system.

---

### 2. Why separate `Transaction` from `CoinPaymentStrategy`?

**Decision**: `Transaction` is independent of payment strategy.

**Rationale**:
- Could reuse `Transaction` for digital payments (stores amount differently)
- Clean separation: `Transaction` = data, `Strategy` = behavior

**Alternative**: Inline coin storage in `CoinPaymentStrategy` (tighter coupling).

---

### 3. Why `computeChangeWithExtra()`?

**Decision**: Compute change including coins user just inserted.

**Rationale**:
- User inserts $10 for $6 item → needs $4 change
- If machine only has $0 in float but user inserted $10, it should use that $10 to make change
- Prevents false "no change" errors

**Example**:
- Float: empty
- User inserts: {TEN=1}
- Price: $6
- Without extra: Cannot make $4 (float is empty) ❌
- With extra: Can return {ONE=4} by using the inserted TEN ✅

---

### 4. Why `synchronized` instead of finer-grained locks?

**Decision**: Single coarse lock on `VendingMachine`.

**Rationale**:
- Requirement: "One transaction at a time"
- Simpler to reason about (no deadlocks)
- Real vending machines are single-threaded by nature

**Alternative**: Lock per slot + lock per cash inventory (supports parallel transactions, but complex).

---

### 5. Why `displayMessage()` instead of returning result objects?

**Decision**: Print to console directly.

**Rationale**:
- Minimal demo design
- Clear immediate feedback

**Production Alternative**: Return `OperationResult<T>` with status/message for UI layer.

---

### 6. Why greedy change algorithm?

**Decision**: Largest denominations first.

**Rationale**:
- Simple and fast
- Works for most coin systems (US denominations are canonical)
- Minimizes coin usage

**Limitation**: Doesn't work for non-canonical systems (e.g., {1, 3, 4} coins for 6 cents: greedy gives {4,1,1}, optimal is {3,3}).

**Alternative**: Dynamic programming for optimal change (overkill for fixed {1,5,10}).

---

## Trade-offs

### 1. Simplicity vs. Full DDD

**Choice**: Simple classes without full domain modeling.

**Gains**:
- Easy to understand
- Low ceremony

**Losses**:
- No domain events (e.g., `ItemDispensed`, `PaymentReceived`)
- No rich domain validation (e.g., `Money` value object)

---

### 2. In-Memory vs. Persistence

**Choice**: No database or file storage.

**Gains**:
- Zero setup
- Fast demo

**Losses**:
- Restart loses inventory/cash
- No audit trail

---

### 3. Synchronous vs. Asynchronous

**Choice**: Blocking operations.

**Gains**:
- Sequential, predictable flow
- Easy atomicity

**Losses**:
- Can't handle concurrent users (deliberate per requirements)
- Hardware I/O would block

---

### 4. Exception Handling vs. Result Types

**Choice**: Throw exceptions for invalid operations.

**Gains**:
- Forces caller to handle errors
- Enables rollback via try-catch

**Losses**:
- Exceptions for control flow (debatable practice)

**Alternative**: Return `Optional<Item>` from `dispenseOne()` and check explicitly.

---

### 5. Tight Payment-Transaction Coupling

**Choice**: `CoinPaymentStrategy` depends on `Transaction`.

**Gains**:
- Reuses coin storage logic

**Losses**:
- `Transaction` not reusable for digital payments (stores coin map)

**Refactor**: Extract `PaymentData` interface, implement `CoinPaymentData` and `DigitalPaymentData`.

---

## Summary

This vending machine design balances:
- **Simplicity**: Minimal classes, clear responsibilities
- **Correctness**: Atomic transactions, validated state transitions
- **Extensibility**: Strategy pattern allows new payment types
- **Maintainability**: Single responsibility, immutable value objects, synchronized concurrency

**Best For**: Learning OO design, interview demos, minimal vending machine systems.

**Not Suitable For**: High-throughput, multi-machine networks, complex payment flows (would need event-driven architecture, saga pattern, distributed transactions).
