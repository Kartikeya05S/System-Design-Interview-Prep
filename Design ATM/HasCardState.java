/** Card inserted, waiting for a correct PIN. Blocks the card after too many tries. */
public class HasCardState implements ATMState {
    private final ATMMachine atm;

    public HasCardState(ATMMachine atm) {
        this.atm = atm;
    }

    @Override
    public void insertCard(Card card) {
        screen("A card is already inserted.");
    }

    @Override
    public void enterPin(String pin) {
        Card card = atm.getCurrentCard();
        if (card.validatePIN(pin)) {
            atm.setCurrentUser(atm.findUser(card.getCardNumber()));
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
            int left = ATMMachine.MAX_PIN_ATTEMPTS - atm.getPinAttempts();
            screen("Incorrect PIN. Attempts remaining: " + left);
        }
    }

    @Override
    public void withdraw(double amount) {
        screen("Please enter your PIN first.");
    }

    @Override
    public void deposit(double amount) {
        screen("Please enter your PIN first.");
    }

    @Override
    public void checkBalance() {
        screen("Please enter your PIN first.");
    }

    @Override
    public void ejectCard() {
        screen("Card ejected.");
        atm.reset();
    }

    private void screen(String message) {
        System.out.println("[ATM SCREEN] " + message);
    }
}
