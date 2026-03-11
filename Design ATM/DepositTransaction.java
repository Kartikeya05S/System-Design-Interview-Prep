public class DepositTransaction extends Transaction {
    private double depositedAmount;

    public DepositTransaction(Account account, double amount) {
        super(account, amount);
        this.depositedAmount = 0;
    }

    @Override
    public boolean execute() {
        try {
            // Step 1: Accept deposit
            displayMessage("Please insert cash into the deposit slot.");
            
            // Simulate deposit acceptance
            depositedAmount = amount;
            
            // Step 2: Credit to account
            account.deposit(amount);
            isSuccessful = true;
            displayMessage("SUCCESS: $" + amount + " deposited. New balance: $" + account.getBalance());
            return true;
        } catch (Exception e) {
            displayMessage("ERROR: Deposit failed. Transaction rolled back.");
            rollback();
            return false;
        }
    }

    @Override
    public void rollback() {
        if (depositedAmount > 0) {
            account.withdraw(depositedAmount);
            depositedAmount = 0;
        }
    }
}
