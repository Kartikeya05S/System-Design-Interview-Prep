import java.util.HashMap;
import java.util.Map;

/**
 * The ATM context. Holds the session data (current card/user, PIN attempts)
 * and the cash, but delegates every user action to the current ATMState.
 *
 * Adding a new state (e.g. OutOfServiceState) means adding one class — the
 * context and existing states don't change. That's the point of the pattern.
 */
public class ATMMachine {
    static final int MAX_PIN_ATTEMPTS = 3;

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
        this.idleState = new IdleState(this);
        this.hasCardState = new HasCardState(this);
        this.authenticatedState = new AuthenticatedState(this);
        this.currentState = idleState;
    }

    // ============== Setup ==============

    public void registerUser(User user) {
        users.put(user.getCard().getCardNumber(), user);
    }

    public void loadCash(int denomination, int count) {
        cashInventory.addCash(denomination, count);
    }

    public void startup() {
        System.out.println("=== ATM Machine Started ===\n");
        System.out.println("[ATM SCREEN] Welcome! Please insert your card.\n");
    }

    public void displayATMStatus() {
        System.out.println("\n=== ATM Status ===");
        cashInventory.displayInventory();
        System.out.println("Total cash in ATM: $" + cashInventory.getTotalCash() + "\n");
    }

    // ============== User actions (delegated to current state) ==============

    public void insertCard(Card card) {
        currentState.insertCard(card);
    }

    public void enterPin(String pin) {
        currentState.enterPin(pin);
    }

    public void withdraw(double amount) {
        currentState.withdraw(amount);
    }

    public void deposit(double amount) {
        currentState.deposit(amount);
    }

    public void checkBalance() {
        currentState.checkBalance();
    }

    public void ejectCard() {
        currentState.ejectCard();
    }

    // ============== Hooks used by the states (package-private) ==============

    void setState(ATMState state) {
        this.currentState = state;
    }

    ATMState getIdleState() {
        return idleState;
    }

    ATMState getHasCardState() {
        return hasCardState;
    }

    ATMState getAuthenticatedState() {
        return authenticatedState;
    }

    User findUser(String cardNumber) {
        return users.get(cardNumber);
    }

    CashInventory getCashInventory() {
        return cashInventory;
    }

    Card getCurrentCard() {
        return currentCard;
    }

    void setCurrentCard(Card card) {
        this.currentCard = card;
    }

    User getCurrentUser() {
        return currentUser;
    }

    void setCurrentUser(User user) {
        this.currentUser = user;
    }

    int getPinAttempts() {
        return pinAttempts;
    }

    void incrementPinAttempts() {
        this.pinAttempts++;
    }

    void resetPinAttempts() {
        this.pinAttempts = 0;
    }

    /** End the session: clear card/user and go back to idle. */
    void reset() {
        this.currentCard = null;
        this.currentUser = null;
        this.pinAttempts = 0;
        this.currentState = idleState;
    }
}
