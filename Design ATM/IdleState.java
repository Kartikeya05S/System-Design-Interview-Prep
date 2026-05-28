/** No card inserted. The only meaningful action is inserting a card. */
public class IdleState implements ATMState {
    private final ATMMachine atm;

    public IdleState(ATMMachine atm) {
        this.atm = atm;
    }

    @Override
    public void insertCard(Card card) {
        if (!card.isActive()) {
            screen("Card is inactive/blocked.");
            return;
        }
        if (atm.findUser(card.getCardNumber()) == null) {
            screen("Card not recognized.");
            return;
        }
        atm.setCurrentCard(card);
        atm.setState(atm.getHasCardState());
        screen("Card accepted. Please enter your PIN.");
    }

    @Override
    public void enterPin(String pin) {
        screen("Please insert a card first.");
    }

    @Override
    public void withdraw(double amount) {
        screen("Please insert a card first.");
    }

    @Override
    public void deposit(double amount) {
        screen("Please insert a card first.");
    }

    @Override
    public void checkBalance() {
        screen("Please insert a card first.");
    }

    @Override
    public void ejectCard() {
        screen("No card to eject.");
    }

    private void screen(String message) {
        System.out.println("[ATM SCREEN] " + message);
    }
}
