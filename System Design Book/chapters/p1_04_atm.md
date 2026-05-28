# ATM — the State Pattern

The single most often-asked LLD that's *meant* to teach you the State pattern.
Many candidates pass it without using State — they juggle boolean flags
("hasCard? authenticated?") and end up with a method full of `if` branches.
The repo's ATM uses real State classes; this chapter walks the model.

## Requirements

- Accept a **card**; authenticate with a **PIN** (lock the card after N wrong).
- Allow **withdrawal**, **deposit**, **balance inquiry** only when
  authenticated.
- Allow **eject** at any time after a card is inserted.
- Reject **out-of-order actions** ("withdraw before inserting card") with a
  clear message — don't crash, don't allow.

## The hard part

The set of legal actions changes with each transition:

```text
   IDLE  ── insertCard ──▶  HAS_CARD  ── enterPin(correct) ──▶  AUTHENTICATED
                                │                                       │
                                │ enterPin(wrong) × N → block card     │
                                │                                       │
            └────────── eject ──┴────────────── eject / completed ──────┘
```

Without State, you write `if (currentCard != null && currentUser != null)` in
every method. With State, each state class only implements the actions that
make sense in that state.

## Design

```text
ATMMachine (context)
  ├── states:  IdleState, HasCardState, AuthenticatedState
  ├── session: currentCard, currentUser, pinAttempts
  ├── data:    users (registry), cashInventory
  └── delegates every user action to currentState

ATMState (interface): insertCard, enterPin, withdraw, deposit,
                     checkBalance, ejectCard
```

<pre class="diagram">
   ┌─────────────────┐    delegates    ┌──────────────────┐
   │   ATMMachine    │ ──────────────▶ │   ATMState iface │
   │  (context;      │                 └────────┬─────────┘
   │   holds session)│            ┌─────────────┼─────────────┐
   └────────┬────────┘            ▼             ▼             ▼
            │              ┌──────────┐  ┌────────────┐ ┌──────────────────┐
            │   setState() │ IdleState│  │HasCardState│ │AuthenticatedState│
            └─────────────▶└──────────┘  └────────────┘ └──────────────────┘
                              each state can call setState(...) to advance
</pre>

## Key code

The context just forwards:

```java
public void withdraw(double amount) { currentState.withdraw(amount); }
public void enterPin(String pin)    { currentState.enterPin(pin); }
```

Each state knows what's legal:

```java
public class IdleState implements ATMState {
    public void insertCard(Card card) {
        if (!card.isActive())              { screen("Card blocked.");       return; }
        if (atm.findUser(card.getNo()) == null) { screen("Unknown card."); return; }
        atm.setCurrentCard(card);
        atm.setState(atm.getHasCardState());
        screen("Card accepted. Please enter your PIN.");
    }
    public void enterPin(String pin)  { screen("Please insert a card first."); }
    public void withdraw(double a)    { screen("Please insert a card first."); }
    /* deposit, checkBalance, ejectCard — same shape */
}
```

`HasCardState.enterPin` is the PIN lockout (note the three-attempt rule):

```java
public void enterPin(String pin) {
    Card card = atm.getCurrentCard();
    if (card.validatePIN(pin)) {
        atm.setCurrentUser(atm.findUser(card.getNo()));
        atm.resetPinAttempts();
        atm.setState(atm.getAuthenticatedState());
        screen("PIN correct. Please select a transaction.");
        return;
    }
    atm.incrementPinAttempts();
    if (atm.getPinAttempts() >= ATMMachine.MAX_PIN_ATTEMPTS) {
        card.deactivate();
        screen("Too many incorrect attempts. Card blocked and retained.");
        atm.reset();
    } else {
        screen("Incorrect PIN. Attempts remaining: " +
               (ATMMachine.MAX_PIN_ATTEMPTS - atm.getPinAttempts()));
    }
}
```

Three properties drop out for free:

- **Out-of-order actions are rejected by state**, not by scattered `if`
  guards. (Try to `withdraw` before inserting a card and `IdleState` answers
  politely.)
- **Adding a new state** (e.g. `OutOfServiceState`, `MaintenanceState`) is a
  single new class; the context and other states don't change.
- **The lockout rule lives in exactly one place** — `HasCardState`.

## Pattern: State + Transaction polymorphism

`AuthenticatedState` doesn't implement withdrawal logic inline — it creates a
`Transaction` (the repo's existing polymorphic hierarchy) and runs it:

```java
public void withdraw(double amount) {
    Transaction txn = new WithdrawalTransaction(
            atm.getCurrentUser().getAccount(), amount, atm.getCashInventory());
    txn.execute();
}
```

That's two patterns stacked **on different axes**:

- **State** governs *which actions are legal*.
- **Transaction polymorphism** (Command-ish) governs *how each action runs*.

This is the rare time stacking patterns is right — they aren't fighting for
the same purpose.

## Concurrency

A physical ATM is single-threaded by nature (one user at a time). For our
LLD it's not the hard part. What does matter is the **session reset on
eject** — clear `currentCard`, `currentUser`, `pinAttempts`, and set state to
`Idle`. The repo's `atm.reset()` is precisely this.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| State pattern | Out-of-order actions rejected naturally; clear extension story | One class per state |
| Transaction polymorphism | Each operation isolated; testable; rollback methods | Small object allocation per transaction |
| Card retention on 3 failures | Real-world security model | A real-world annoying UX (we keep the card) |

<div class="revision" markdown="1">

**Revision card — ATM**

- **State pattern is the entire point.** Each `ATMState` implements every
  action but only the legal ones do something useful.
- Context (`ATMMachine`) holds session data + delegates every method to
  `currentState`.
- **PIN lockout** lives in `HasCardState` — N wrong attempts → deactivate
  card + reset.
- Transactions remain a separate polymorphism (Command-ish) so logic stays
  modular.

</div>
