import java.util.Map;

/** One recorded expense: who paid, how much, and each participant's share. */
public class Expense {
    private final String id;
    private final String description;
    private final double amount;
    private final String paidByUserId;
    private final Map<String, Double> shares; // userId -> amount this user owes for this expense

    public Expense(String id, String description, double amount, String paidByUserId, Map<String, Double> shares) {
        this.id = id;
        this.description = description;
        this.amount = amount;
        this.paidByUserId = paidByUserId;
        this.shares = shares;
    }

    public String getId() {
        return id;
    }

    public String getDescription() {
        return description;
    }

    public double getAmount() {
        return amount;
    }

    public String getPaidByUserId() {
        return paidByUserId;
    }

    public Map<String, Double> getShares() {
        return shares;
    }
}
