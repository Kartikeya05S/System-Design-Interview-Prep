/**
 * State pattern: each concrete state decides what the ATM does for a given
 * action. The ATM (context) just forwards calls to its current state, so the
 * messy "which actions are legal right now" logic lives in one class per state
 * instead of in a tangle of if/else flags.
 */
public interface ATMState {
    void insertCard(Card card);
    void enterPin(String pin);
    void withdraw(double amount);
    void deposit(double amount);
    void checkBalance();
    void ejectCard();
}
