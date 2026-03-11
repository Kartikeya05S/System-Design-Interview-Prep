# Vending Machine - Low Level Design

A minimal Object-Oriented Design of a vending machine that supports coin-based payments,
item selection, atomic purchase flow, refunds, and inventory management.

## Features

✅ Accepts fixed coin denominations ($1, $5, $10)  
✅ View available items with code, price, and quantity  
✅ Select item by code and dispense on sufficient funds  
✅ Returns change when overpaid  
✅ Cancel transaction with full refund  
✅ Restock or add new items  
✅ Displays intermediate states (inserted amount, selection, refund, etc.)

## Architecture

### Core Classes

| Class | Responsibility |
|-------|-----------------|
| `VendingMachine` | Orchestrates user flow, state transitions, and atomic purchase |
| `Inventory` | Stores item slots and supports add/restock |
| `Slot` | Holds an `Item` and its quantity |
| `Item` | Represents a vendable product |
| `CashInventory` | Tracks coin counts and computes change |
| `Transaction` | Holds inserted coins and selection |
| `Coin` | Supported denominations |
| `VendingState` | Intermediate state indicator |
| `PaymentStrategy` | Abstraction for payment methods |
| `CoinPaymentStrategy` | Coin-based implementation using `CashInventory` |
| `PaymentCheck` | Encapsulates payment validation result |

### Design Principles

1. **Maintainability**: Single-responsibility classes and clear method boundaries
2. **Atomicity**: Purchase either dispenses item + change or refunds fully
3. **Concurrency Control**: `synchronized` APIs lock one transaction at a time
4. **Extensibility**: New payment types can be added by extending the payment layer

### Purchase Flow (Atomic)

```
1. Insert Coins → 2. Select Item
    ↓
3. Validate stock & funds → 4. Compute change plan
    ↓
5. Apply cash updates → 6. Dispense item → 7. Dispense change
    ↓
8. On any failure → rollback + refund
```

## Usage

Compile all Java files:
```bash
javac *.java
```

Run the demo:
```bash
java VendingMachineDemo
```

## Extension Points

- Add `DigitalPaymentStrategy` (e.g., UPI, card) without changing `VendingMachine`
- Add persistence for inventory and cash balances
- Add event logging and transaction history

## Limitations (For Minimal Design)

- In-memory storage only
- No hardware integration (dispensing, coin validation)
- No user authentication

These can be added with minimal changes to the current class structure.
