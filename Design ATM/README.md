# ATM System - Low Level Design

A minimal but complete Object-Oriented Design of an ATM system that demonstrates modularity, extensibility, maintainability, and transaction atomicity.

## Features

✅ **Card & PIN Authentication**  
✅ **Cash Withdrawal** with denomination-based dispensing  
✅ **Cash Deposit** with immediate balance update  
✅ **Balance Inquiry**  
✅ **ATM Cash Inventory Management** by denomination  
✅ **Automatic Card Ejection** after transactions  
✅ **Transaction Atomicity** with rollback support  
✅ **Error Handling** for insufficient balance/cash scenarios  

## Architecture

### Core Classes

| Class | Responsibility |
|-------|-----------------|
| `ATMMachine` | Main orchestrator; manages user sessions and transactions |
| `User` | Represents a cardholder with card and account |
| `Card` | Encapsulates card number, PIN validation, and status |
| `Account` | Manages account balance with thread-safe operations |
| `Transaction` (Abstract) | Base class for all transaction types |
| `WithdrawalTransaction` | Handles cash withdrawal with atomicity |
| `DepositTransaction` | Handles cash deposit with rollback |
| `BalanceInquiryTransaction` | Displays current balance |
| `CashInventory` | Manages cash by denomination and dispensing logic |

### Design Principles

1. **Modularity**: Each class has a single responsibility
2. **Extensibility**: New transaction types can be added by extending `Transaction`
3. **Maintainability**: Clear method names, proper encapsulation
4. **Atomicity**: Withdrawal/Deposit follow multi-step transactions with rollback on failure
5. **Thread Safety**: `synchronized` methods for concurrent access protection

### Transaction Flow (Withdrawal Example)

```
1. Insert Card → 2. Authenticate (PIN) → 3. Request Withdrawal
    ↓
4. Verify Balance → 5. Verify ATM has cash → 6. Debit Account
    ↓
7. Dispense Cash → 8. On Success: Confirm | On Failure: Rollback
    ↓
9. Eject Card
```

### Atomicity Guarantee

Each transaction follows the pattern:
- **Execute**: Perform all steps sequentially
- **Verify**: Check each step's success condition
- **Rollback**: If any step fails, restore previous state

Example: Withdrawal aborts if cash dispensing fails after debiting account → funds are restored.

## Usage

Compile all Java files:
```bash
javac *.java
```

Run the demo:
```bash
java ATMDemo
```

## Sample Output

```
=== ATM Machine Started ===

[ATM SCREEN] Welcome to ATM
[ATM SCREEN] Please insert your card...

[ATM SCREEN] Card inserted successfully.

[ATM SCREEN] Authentication successful!

[ATM SCREEN] Your current balance is: $5000

[ATM SCREEN] Select Transaction:
...
[ATM SCREEN] SUCCESS: $500 withdrawn. New balance: $4500
[ATM SCREEN] Please take your card.
[ATM SCREEN] Card ejected.
```

## Extension Points

### Adding New Transaction Types
Create a new class extending `Transaction`:

```java
public class TransferTransaction extends Transaction {
    private Account targetAccount;
    
    @Override
    public boolean execute() {
        // Implement transfer logic
    }
    
    @Override
    public void rollback() {
        // Implement rollback
    }
}
```

### Adding New Denominations
Update `CashInventory.SUPPORTED_DENOMINATIONS`:

```java
private static final int[] SUPPORTED_DENOMINATIONS = {100, 50, 20, 10, 5, 1};
```

## Key Design Decisions

- **Synchronization**: `synchronized` methods ensure atomicity in multi-threaded scenarios
- **Transaction Pattern**: Abstract base class enables new transaction types without modifying core ATM logic
- **Denomination Greedy Algorithm**: Uses highest denominations first for cash dispensing
- **Card Ejection**: Automatic after every transaction for security
- **Separation of Concerns**: CashInventory handles only cash, Account handles only balance

## Limitations (For Minimal Design)

- No database integration (users stored in-memory)
- No transaction history/logging
- No fraud detection or duplicate transaction prevention
- No network connectivity for real bank systems
- Simplified cash acceptance (no bill validation)

These can be added as extensions without breaking existing code.
