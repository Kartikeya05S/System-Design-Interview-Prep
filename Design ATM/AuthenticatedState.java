/**
 * PIN verified. Transactions are allowed. Each operation is delegated to a
 * Transaction object (Strategy/Command-style), keeping the state focused on
 * "which actions are legal" rather than how each one works.
 */
public class AuthenticatedState implements ATMState {
    private final ATMMachine atm;

    public AuthenticatedState(ATMMachine atm) {
        this.atm = atm;
    }

    @Override
    public void insertCard(Card card) {
        screen("A transaction is already in progress.");
    }

    @Override
    public void enterPin(String pin) {
        screen("You are already authenticated.");
    }

    @Override
    public void withdraw(double amount) {
        Transaction txn = new WithdrawalTransaction(
                atm.getCurrentUser().getAccount(), amount, atm.getCashInventory());
        txn.execute();
    }

    @Override
    public void deposit(double amount) {
        Transaction txn = new DepositTransaction(atm.getCurrentUser().getAccount(), amount);
        txn.execute();
    }

    @Override
    public void checkBalance() {
        Transaction txn = new BalanceInquiryTransaction(atm.getCurrentUser().getAccount());
        txn.execute();
    }

    @Override
    public void ejectCard() {
        screen("Card ejected. Thank you for using our ATM.");
        atm.reset();
    }

    private void screen(String message) {
        System.out.println("[ATM SCREEN] " + message);
    }
}
