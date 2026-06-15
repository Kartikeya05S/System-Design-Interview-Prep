<div class="title-page">
<div class="title">ATM</div>
<div class="subtitle">A Complete System Design — LLD + Scaling to a Bank's ATM Network</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

The ATM is the **textbook State pattern** problem. The single
most-asked LLD where many candidates pass without using State —
they juggle boolean flags (`hasCard?`, `authenticated?`) and end
up with methods full of `if` branches. The repo's ATM uses real
State classes; this book walks why that's the right choice.

# Part I — The Problem

## Chapter 1 — What an ATM does

The user-visible flow:

```text
1. Insert card.
2. Enter PIN (3 attempts before lockout).
3. Choose: balance / withdraw / deposit.
4. For withdrawal: enter amount; receive cash.
5. For deposit: enter amount; insert cash; account credited.
6. Eject card.
```

Six steps. Each requires being in a specific state. Trying to
"withdraw" before "insert card" must be rejected cleanly — **not
crash**.

## Chapter 2 — Requirements

### Functional
- Insert/eject card; authenticate via PIN.
- **3-strike PIN lockout** → card blocked + retained.
- Withdraw, deposit, check balance — only when authenticated.
- Eject at any time after card inserted.
- **Reject out-of-order actions** cleanly.

### Non-functional
- **State-driven**: actions are only legal in certain states.
- **Money-correct**: never debit without dispensing; never
  dispense without debiting.
- **Auditable**: every transaction logged.

### Out of scope
- Cross-bank withdrawals (covered in scale-up).
- Cash logistics (refill).
- Card issuance.

## Chapter 3 — One sentence

> *"An ATM using the textbook State pattern (Idle → HasCard →
> Authenticated) with PIN lockout, plus Transaction polymorphism
> for withdrawal/deposit/balance, and a two-phase HOLD →
> CONFIRM/REVERSE protocol for money correctness."*

# Part II — Low-Level Design

## Chapter 4 — The six-step playbook

1. **Scope.** Single ATM. State pattern; transactions.
2. **Nouns.** `ATMMachine`, `ATMState` (interface), `IdleState`,
   `HasCardState`, `AuthenticatedState`, `Card`, `User`,
   `Account`, `Transaction` (abstract), `WithdrawalTransaction`,
   `DepositTransaction`, `BalanceInquiryTransaction`, `CashInventory`.
3. **Behaviors.** `insertCard`, `enterPin`, `withdraw`, `deposit`,
   `checkBalance`, `ejectCard`.
4. **Pattern.** **State** (context + 3 state classes); **Command-like
   Transaction** for operations.
5. **API.** Above.
6. **Hard part.** The set of legal actions depends on state.

## Chapter 5 — Why the State pattern

The naive design uses flags:

```java
public class ATMMachine {
    private Card currentCard;
    private User currentUser;
    private int pinAttempts;

    public void withdraw(double amount) {
        if (currentCard == null) return print("Insert card first");
        if (currentUser == null) return print("Enter PIN first");
        // ... finally the actual logic
    }
}
```

**Six methods × three checks each = 18 `if`-statements.** Adding
a fourth state (e.g., MAINTENANCE) doubles the conditionals.

The State pattern lifts the "which actions are legal here?"
question **into the type system**:

```java
public class ATMMachine {
    private ATMState currentState = idleState;

    public void withdraw(double amount) {
        currentState.withdraw(amount);    // delegated
    }
}

public class IdleState implements ATMState {
    public void withdraw(double amount) {
        print("Please insert a card first.");
    }
    // ... insertCard transitions to HasCardState
}

public class AuthenticatedState implements ATMState {
    public void withdraw(double amount) {
        Transaction t = new WithdrawalTransaction(currentUser.getAccount(), amount, atm.getCashInventory());
        t.execute();
    }
}
```

**Each state knows what's legal in that state.** Adding a state
means adding a class — no conditionals to update elsewhere.

## Chapter 6 — The class diagram

```text
                ┌──────────────────────────┐
                │ ATMMachine               │
                │  currentState             │
                │  idleState, hasCardState, │
                │  authenticatedState       │
                │  currentCard, currentUser │
                │  pinAttempts              │
                │  cashInventory            │
                │  ──────────────           │
                │  insertCard(card)         │   delegate to
                │  enterPin(pin)            │   currentState
                │  withdraw(amount)         │
                │  deposit(amount)          │
                │  checkBalance()           │
                │  ejectCard()              │
                │  setState(s) — internal   │
                └────────────┬─────────────┘
                              │ delegates
                              ▼
                ┌──────────────────────────┐
                │ ATMState (interface)     │
                │  insertCard               │
                │  enterPin                 │
                │  withdraw                 │
                │  deposit                  │
                │  checkBalance             │
                │  ejectCard                │
                └────┬─────┬─────┬─────────┘
                     │     │     │
                     ▼     ▼     ▼
                ┌─────┐ ┌──────┐ ┌─────────────────┐
                │Idle │ │HasCard│ │ Authenticated   │
                │State│ │State  │ │ State           │
                └─────┘ └──────┘ └─────────────────┘

   Transaction (abstract): WithdrawalTransaction,
                            DepositTransaction,
                            BalanceInquiryTransaction
```

**Reading the diagram.** Three states, each implementing the same
`ATMState` interface. The `ATMMachine` is the **Context** — it
holds session data + delegates every method to `currentState`.

**Transaction polymorphism is the second pattern** — each
operation is its own class with `execute()` + `rollback()`.

## Chapter 7 — The `ATMState` interface + states

```java
public interface ATMState {
    void insertCard(Card card);
    void enterPin(String pin);
    void withdraw(double amount);
    void deposit(double amount);
    void checkBalance();
    void ejectCard();
}

public class IdleState implements ATMState {
    private final ATMMachine atm;

    public void insertCard(Card card) {
        if (!card.isActive()) { screen("Card is blocked."); return; }
        if (atm.findUser(card.getNumber()) == null) {
            screen("Card not recognized."); return;
        }
        atm.setCurrentCard(card);
        atm.setState(atm.getHasCardState());
        screen("Card accepted. Enter PIN.");
    }

    public void enterPin(String pin)   { screen("Insert card first."); }
    public void withdraw(double a)     { screen("Insert card first."); }
    public void deposit(double a)      { screen("Insert card first."); }
    public void checkBalance()         { screen("Insert card first."); }
    public void ejectCard()            { screen("No card to eject."); }
}

public class HasCardState implements ATMState {
    private final ATMMachine atm;

    public void enterPin(String pin) {
        Card card = atm.getCurrentCard();
        if (card.validatePIN(pin)) {
            atm.setCurrentUser(atm.findUser(card.getNumber()));
            atm.resetPinAttempts();
            atm.setState(atm.getAuthenticatedState());
            screen("PIN correct. Select transaction.");
            return;
        }
        atm.incrementPinAttempts();
        if (atm.getPinAttempts() >= ATMMachine.MAX_PIN_ATTEMPTS) {
            card.deactivate();
            screen("Too many attempts. Card blocked and retained.");
            atm.reset();
        } else {
            int left = ATMMachine.MAX_PIN_ATTEMPTS - atm.getPinAttempts();
            screen("Incorrect PIN. " + left + " attempts left.");
        }
    }

    public void insertCard(Card card)  { screen("Card already inserted."); }
    public void withdraw(double a)     { screen("Enter PIN first."); }
    public void deposit(double a)      { screen("Enter PIN first."); }
    public void checkBalance()         { screen("Enter PIN first."); }

    public void ejectCard() {
        screen("Card ejected.");
        atm.reset();
    }
}

public class AuthenticatedState implements ATMState {
    private final ATMMachine atm;

    public void withdraw(double amount) {
        Transaction t = new WithdrawalTransaction(
            atm.getCurrentUser().getAccount(), amount, atm.getCashInventory());
        t.execute();
    }

    public void deposit(double amount) {
        Transaction t = new DepositTransaction(
            atm.getCurrentUser().getAccount(), amount);
        t.execute();
    }

    public void checkBalance() {
        Transaction t = new BalanceInquiryTransaction(
            atm.getCurrentUser().getAccount());
        t.execute();
    }

    public void ejectCard() {
        screen("Card ejected. Thank you.");
        atm.reset();
    }

    public void insertCard(Card c)     { screen("Transaction in progress."); }
    public void enterPin(String pin)   { screen("Already authenticated."); }
}
```

**Three properties drop out for free:**

1. **Out-of-order actions are rejected by state**, not by
   scattered `if` guards.
2. **Adding a state** (`MaintenanceState`, `OutOfServiceState`) is
   one new class — context and other states unchanged.
3. **PIN lockout lives in exactly one place** — `HasCardState.enterPin`.

## Chapter 8 — The `ATMMachine` (context)

```java
public class ATMMachine {
    public static final int MAX_PIN_ATTEMPTS = 3;

    private final ATMState idleState;
    private final ATMState hasCardState;
    private final ATMState authenticatedState;
    private ATMState currentState;

    private final CashInventory cashInventory = new CashInventory();
    private final Map<String, User> users = new HashMap<>();
    private Card currentCard;
    private User currentUser;
    private int pinAttempts;

    public ATMMachine() {
        idleState = new IdleState(this);
        hasCardState = new HasCardState(this);
        authenticatedState = new AuthenticatedState(this);
        currentState = idleState;
    }

    // Delegate every method.
    public void insertCard(Card c)        { currentState.insertCard(c); }
    public void enterPin(String pin)      { currentState.enterPin(pin); }
    public void withdraw(double amount)   { currentState.withdraw(amount); }
    public void deposit(double amount)    { currentState.deposit(amount); }
    public void checkBalance()             { currentState.checkBalance(); }
    public void ejectCard()                { currentState.ejectCard(); }

    void reset() {
        currentCard = null;
        currentUser = null;
        pinAttempts = 0;
        currentState = idleState;
    }
    // ... getters and setters used by states
}
```

**The context is a thin delegator.** All real logic lives in
states. Adding a new operation (`changePIN`) is:
1. One new method on the `ATMState` interface.
2. Implementation in the states where it's legal.
3. Default implementation ("not allowed here") in the others.

## Chapter 9 — Transaction polymorphism

```java
public abstract class Transaction {
    protected final Account account;
    protected final double amount;

    public abstract boolean execute();
    public abstract void rollback();
}

public class WithdrawalTransaction extends Transaction {
    private final CashInventory cash;

    public boolean execute() {
        if (account.getBalance() < amount) return reject("Insufficient balance");
        if (!cash.canDispense(amount))     return reject("ATM cannot dispense exact amount");

        if (!account.withdraw(amount))     return reject("Account update failed");
        try {
            cash.dispenseCash(amount);
            return success("Withdrew $" + amount);
        } catch (Exception e) {
            rollback();                     // restore the balance
            return reject("Dispense failed");
        }
    }

    public void rollback() { account.deposit(amount); }
}
```

**The rollback path** is the gem — if `cash.dispenseCash` throws
(physical mechanism failure), we restore the balance. No money
debited without cash dispensed.

## Chapter 10 — Tests

| Scenario | Assertion |
|---|---|
| Insert card | State → HasCard |
| Enter correct PIN | State → Authenticated |
| Enter wrong PIN 3× | Card blocked + retained |
| Withdraw from Idle | "Insert card first" |
| Withdraw with insufficient balance | Reject; balance unchanged |
| Dispense fails | Balance restored (rollback) |
| Eject from Authenticated | State → Idle; session cleared |

## Chapter 11 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| State pattern (3 classes) | Out-of-order actions natural | One class per state |
| Transaction polymorphism | Clean separation | More classes |
| Method-per-action interface | Adding action touches every state | Or use Visitor for variability |
| In-memory cash inventory | Simple; correct at LLD level | HLD persists |

# Part III — Scaling to a Bank's ATM Network

## Chapter 12 — From one ATM to 20,000

The single-machine LLD is correct as-is — a physical ATM is one
user at a time. The interesting scaling concerns live at the
**network** level.

### 12.1 Architecture

```text
ATM (20K of them) ── secure session ──▶ ┌──────────────────────┐
                                         │  Gateway / Switch    │
                                         └──────────┬───────────┘
                                                    │
                                                    ▼
                                         ┌──────────────────────┐
                                         │ Transaction service  │
                                         └──────────┬───────────┘
                                                    │ 2-phase, idempotent
                                                    ▼
                                         ┌──────────────────────┐
                                         │ Core banking (SQL,   │
                                         │ ACID, replicated)    │
                                         └──────────────────────┘
                                                    │
                                                    ▼
                                         ┌──────────────────────┐
                                         │ Fraud + audit (Kafka │
                                         │ event log)           │
                                         └──────────────────────┘
```

### 12.2 The interesting problem: HOLD → CONFIRM / REVERSE

A withdrawal that **debits the account** but **fails to dispense
cash** is the worst-case outcome. The standard pattern:

```text
1. ATM:    request HOLD ($100) → core banking puts a HOLD on the
                                  account (idempotent by atmTxnId)
2. Core:   acks hold
3. ATM:    dispense the cash (physical)
4. ATM:    CONFIRM or REVERSE
5. Core:   converts HOLD to DEBIT or releases it
```

If the ATM crashes between 3 and 4, a **reconciliation job**
sweeps stale holds after T minutes; queries the ATM (or asks a
human) what happened.

Every step carries a **client-supplied transaction id** so retries
don't create double-debits.

### 12.3 Cross-bank withdrawals

A withdrawal at Bank A's ATM with Bank B's card flows through an
**interchange network** (Visa Plus, Cirrus). Settlement between
banks is **eventually consistent** — actual money moves in
batches (sometimes nightly).

The cardholder sees the debit immediately; inter-bank
reconciliation runs in the background.

### 12.4 Fraud and audit

Every event (card inserted, PIN attempt, dispense, balance
inquiry) → Kafka. Two consumers:
- **Fraud detector**: per-card velocity, unusual amounts,
  blocked-list match.
- **Audit projection**: immutable log of every transaction.

### 12.5 The State pattern survives unchanged

The session lives on the ATM (offline-capable for brief network
blips); the cloud-side `Transaction` is a separate authoritative
object. **The LLD's State pattern is preserved on the ATM**;
the cloud doesn't care about the ATM's state machine.

## Chapter 13 — Wrap-up

**What survives**: the State pattern on the ATM itself. The
distributed dance is **the same Saga** we've seen elsewhere —
idempotency keys, two-phase HOLD/CONFIRM, fraud + audit on Kafka.

## Chapter 14 — Revision card

<div class="revision" markdown="1">

**Revision card — ATM**

**LLD**
- **State pattern is the whole point.** 3 states (Idle, HasCard,
  Authenticated); each implements every action; only the legal
  ones do something.
- **Transaction polymorphism** for withdraw/deposit/balance.
- **PIN lockout** lives in `HasCardState`.
- **Rollback** in `WithdrawalTransaction` if dispense fails.

**Scale-up (bank network)**
- **HOLD → CONFIRM/REVERSE** to prevent debit-without-cash.
- **Idempotency keys** on every step.
- **Reconciliation job** sweeps stale holds.
- **Interchange networks** for cross-bank; eventual settlement.
- **Fraud + audit on Kafka**, async.

**Hard part**: out-of-order actions rejected naturally. The LLD's
State pattern + the HLD's Saga both handle their layer.

</div>

## Chapter 15 — Elevator pitch

> *"The textbook State pattern: ATMMachine context with three
> state classes; each implements every action with appropriate
> default ('not allowed here') or real logic. PIN lockout in
> HasCardState; transactions polymorphic. At network scale, a
> HOLD → CONFIRM/REVERSE two-phase protocol prevents
> debited-but-not-dispensed; idempotency keys at every step;
> reconciliation sweeps stuck holds; fraud and audit live on a
> Kafka event stream."*
