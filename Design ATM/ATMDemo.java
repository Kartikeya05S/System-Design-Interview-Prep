public class ATMDemo {
    public static void main(String[] args) {
        // Initialize ATM with cash loaded
        ATMMachine atm = new ATMMachine();

        // Create users with cards and accounts
        Card card1 = new Card("1234567890", "1234");
        Account account1 = new Account("ACC001", "John Doe", 5000);
        User user1 = new User("USER001", card1, account1);

        Card card2 = new Card("9876543210", "5678");
        Account account2 = new Account("ACC002", "Jane Smith", 3000);
        User user2 = new User("USER002", card2, account2);

        // Register users
        atm.registerUser(user1);
        atm.registerUser(user2);
        
        // Load cash into ATM via backdoor method
        atm.loadCash(100, 50);
        atm.loadCash(50, 40);
        atm.loadCash(20, 30);
        atm.loadCash(10, 20);
        
        atm.displayATMStatus();

        // Startup ATM
        atm.startup();

        // Simulate User 1 Transaction
        System.out.println("========== USER 1 TRANSACTIONS ==========\n");
        atm.insertCard(card1);
        atm.enterPin("1234");
        atm.checkBalance();

        atm.withdraw(500);
        atm.checkBalance();

        atm.ejectCard();

        // Simulate User 2 Transaction
        System.out.println("\n========== USER 2 TRANSACTIONS ==========\n");
        Card card2Obj = new Card("9876543210", "5678");
        atm.insertCard(card2Obj);
        atm.enterPin("5678");
        atm.checkBalance();

        atm.deposit(1000);
        atm.checkBalance();

        atm.ejectCard();

        // Acting out of order is rejected by the current state, not a crash
        System.out.println("\n========== OUT-OF-ORDER ACTION TEST ==========\n");
        atm.withdraw(100);      // no card inserted
        atm.insertCard(card2Obj);
        atm.withdraw(100);      // PIN not entered yet
        atm.ejectCard();

        // Simulate failed withdrawal (insufficient balance)
        System.out.println("\n========== FAILED WITHDRAWAL TEST ==========\n");
        atm.insertCard(card1);
        atm.enterPin("1234");
        atm.withdraw(10000); // More than balance
        atm.ejectCard();

        // Wrong PIN 3 times -> card blocked and retained
        System.out.println("\n========== PIN LOCKOUT TEST ==========\n");
        atm.insertCard(card1);
        atm.enterPin("0000");
        atm.enterPin("1111");
        atm.enterPin("2222");
        atm.insertCard(card1); // card now blocked

        System.out.println("\n========== ATM DEMO COMPLETE ==========");
    }
}
