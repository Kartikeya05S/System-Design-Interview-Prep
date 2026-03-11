public class WithdrawalTransaction extends Transaction {
    private CashInventory cashInventory;

    public WithdrawalTransaction(Account account, double amount, CashInventory cashInventory) {
        super(account, amount);
        this.cashInventory = cashInventory;
    }

    @Override
    public boolean execute() {
        // Step 1: Verify sufficient balance
        if (account.getBalance() < amount) {
            displayMessage("ERROR: Insufficient balance. Current balance: $" + account.getBalance());
            return false;
        }

        // Step 2: Verify ATM has enough cash in required denominations
        if (!cashInventory.canDispense(amount)) {
            displayMessage("ERROR: ATM does not have sufficient cash in required denominations.");
            return false;
        }

        // Step 3: Debit from account (atomic operation)
        if (!account.withdraw(amount)) {
            displayMessage("ERROR: Unable to process withdrawal.");
            return false;
        }

        // Step 4: Dispense cash from ATM inventory
        try {
            cashInventory.dispenseCash(amount);
            isSuccessful = true;
            displayMessage("SUCCESS: $" + amount + " withdrawn. New balance: $" + account.getBalance());
            return true;
        } catch (Exception e) {
            // Rollback: restore account balance if dispensing fails
            rollback();
            displayMessage("ERROR: Cash dispensing failed. Transaction rolled back.");
            return false;
        }
    }

    @Override
    public void rollback() {
        account.deposit(amount);
    }
}
