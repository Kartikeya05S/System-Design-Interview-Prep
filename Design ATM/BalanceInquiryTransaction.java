public class BalanceInquiryTransaction extends Transaction {
    public BalanceInquiryTransaction(Account account) {
        super(account, 0);
    }

    @Override
    public boolean execute() {
        try {
            double balance = account.getBalance();
            displayMessage("Your current balance is: $" + balance);
            isSuccessful = true;
            return true;
        } catch (Exception e) {
            displayMessage("ERROR: Unable to retrieve balance.");
            return false;
        }
    }

    @Override
    public void rollback() {
        // No rollback needed for balance inquiry
    }
}
