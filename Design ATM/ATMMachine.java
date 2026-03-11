import java.util.*;

public class ATMMachine {
    private CashInventory cashInventory;
    private Map<String, User> users; // cardNumber -> User
    private User currentUser;
    private Card currentCard;

    public ATMMachine() {
        this.cashInventory = new CashInventory();
        this.users = new HashMap<>();
        this.currentUser = null;
        this.currentCard = null;
    }

    public void registerUser(User user) {
        users.put(user.getCard().getCardNumber(), user);
    }

    public void loadCash(int denomination, int count) {
        cashInventory.addCash(denomination, count);
    }

    public void startup() {
        System.out.println("=== ATM Machine Started ===\n");
        showWelcome();
    }

    private void showWelcome() {
        System.out.println("[ATM SCREEN] Welcome to ATM");
        System.out.println("[ATM SCREEN] Please insert your card...\n");
    }

    public boolean insertCard(Card card) {
        if (!card.isActive()) {
            System.out.println("[ATM SCREEN] ERROR: Card is inactive/blocked.\n");
            return false;
        }

        String cardNumber = card.getCardNumber();
        if (!users.containsKey(cardNumber)) {
            System.out.println("[ATM SCREEN] ERROR: Card not recognized.\n");
            ejectCard();
            return false;
        }

        this.currentCard = card;
        System.out.println("[ATM SCREEN] Card inserted successfully.\n");
        return true;
    }

    public boolean authenticateUser(String pin) {
        if (currentCard == null) {
            System.out.println("[ATM SCREEN] ERROR: No card inserted.\n");
            return false;
        }

        if (!currentCard.validatePIN(pin)) {
            System.out.println("[ATM SCREEN] ERROR: Invalid PIN.\n");
            ejectCard();
            return false;
        }

        this.currentUser = users.get(currentCard.getCardNumber());
        System.out.println("[ATM SCREEN] Authentication successful!\n");
        return true;
    }

    public void showMenu() {
        System.out.println("[ATM SCREEN] Select Transaction:");
        System.out.println("1. Withdraw Cash");
        System.out.println("2. Deposit Cash");
        System.out.println("3. Check Balance");
        System.out.println("4. Exit\n");
    }

    public void processWithdrawal(double amount) {
        if (currentUser == null) {
            System.out.println("[ATM SCREEN] ERROR: Not authenticated.\n");
            return;
        }

        Transaction transaction = new WithdrawalTransaction(currentUser.getAccount(), amount, cashInventory);
        transaction.execute();
        System.out.println();
    }

    public void processDeposit(double amount) {
        if (currentUser == null) {
            System.out.println("[ATM SCREEN] ERROR: Not authenticated.\n");
            return;
        }

        Transaction transaction = new DepositTransaction(currentUser.getAccount(), amount);
        transaction.execute();
        System.out.println();
    }

    public void checkBalance() {
        if (currentUser == null) {
            System.out.println("[ATM SCREEN] ERROR: Not authenticated.\n");
            return;
        }

        Transaction transaction = new BalanceInquiryTransaction(currentUser.getAccount());
        transaction.execute();
        System.out.println();
    }

    public void ejectCard() {
        if (currentCard != null) {
            System.out.println("[ATM SCREEN] Please take your card.");
            currentCard = null;
            currentUser = null;
            System.out.println("[ATM SCREEN] Card ejected.\n");
        }
    }

    public void displayATMStatus() {
        System.out.println("\n=== ATM Status ===");
        cashInventory.displayInventory();
        System.out.println("Total cash in ATM: $" + cashInventory.getTotalCash() + "\n");
    }
}
