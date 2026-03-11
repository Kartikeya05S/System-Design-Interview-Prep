public abstract class Transaction {
    protected Account account;
    protected double amount;
    protected boolean isSuccessful;
    protected String transactionId;

    public Transaction(Account account, double amount) {
        this.account = account;
        this.amount = amount;
        this.isSuccessful = false;
        this.transactionId = generateTransactionId();
    }

    public abstract boolean execute();

    public abstract void rollback();

    public boolean isSuccessful() {
        return isSuccessful;
    }

    public String getTransactionId() {
        return transactionId;
    }

    public double getAmount() {
        return amount;
    }

    protected String generateTransactionId() {
        return "TXN_" + System.currentTimeMillis();
    }

    protected void displayMessage(String message) {
        System.out.println("[ATM SCREEN] " + message);
    }
}
