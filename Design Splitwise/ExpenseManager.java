import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Tracks users, records expenses, and keeps running balances.
 *
 * Balance model: balances[a][b] = how much `a` owes `b`. Every update touches
 * both directions so the sheet stays net (if a owes b 100 and b owes a 30, we
 * store +70 / -70). showBalances prints only the positive side of each pair.
 */
public class ExpenseManager {
    private final Map<String, User> users = new HashMap<>();
    private final List<Expense> expenses = new ArrayList<>();
    private final Map<String, Map<String, Double>> balances = new HashMap<>();
    private int expenseCounter = 0;

    public void addUser(User user) {
        users.put(user.getId(), user);
        balances.putIfAbsent(user.getId(), new HashMap<>());
    }

    /**
     * Record an expense. `paidBy` covered `amount`; the strategy decides how much
     * each participant owes. Participants then owe their share back to the payer.
     */
    public Expense addExpense(String description, double amount, String paidBy,
                              List<String> participants, SplitStrategy strategy, List<Double> values) {
        requireUser(paidBy);
        for (String p : participants) {
            requireUser(p);
        }

        Map<String, Double> shares = strategy.computeShares(amount, participants, values);

        for (Map.Entry<String, Double> entry : shares.entrySet()) {
            String participant = entry.getKey();
            double share = entry.getValue();
            if (participant.equals(paidBy)) {
                continue; // the payer doesn't owe themselves
            }
            adjust(participant, paidBy, share);
        }

        Expense expense = new Expense("EXP" + (++expenseCounter), description, amount, paidBy, shares);
        expenses.add(expense);
        return expense;
    }

    /** Record a direct payment that settles part (or all) of what `from` owes `to`. */
    public void settleUp(String from, String to, double amount) {
        requireUser(from);
        requireUser(to);
        adjust(from, to, -amount); // paying reduces what `from` owes `to`
    }

    /** Print every outstanding debt. */
    public void showBalances() {
        System.out.println("--- Balances ---");
        boolean any = false;
        for (String a : balances.keySet()) {
            for (Map.Entry<String, Double> e : balances.get(a).entrySet()) {
                String b = e.getKey();
                double owed = e.getValue();
                if (owed > 0.001) {
                    System.out.printf("%s owes %s: $%.2f%n", name(a), name(b), owed);
                    any = true;
                }
            }
        }
        if (!any) {
            System.out.println("Everyone is settled up.");
        }
    }

    /** What a single user owes / is owed, netted per counterparty. */
    public void showBalancesFor(String userId) {
        requireUser(userId);
        System.out.println("--- Balances for " + name(userId) + " ---");
        boolean any = false;
        for (Map.Entry<String, Double> e : balances.get(userId).entrySet()) {
            double owed = e.getValue();
            if (owed > 0.001) {
                System.out.printf("  owes %s: $%.2f%n", name(e.getKey()), owed);
                any = true;
            } else if (owed < -0.001) {
                System.out.printf("  is owed by %s: $%.2f%n", name(e.getKey()), -owed);
                any = true;
            }
        }
        if (!any) {
            System.out.println("  all settled.");
        }
    }

    // ---- helpers ----

    private void adjust(String from, String to, double amount) {
        balances.get(from).merge(to, amount, Double::sum);
        balances.get(to).merge(from, -amount, Double::sum);
    }

    private void requireUser(String id) {
        if (!users.containsKey(id)) {
            throw new IllegalArgumentException("Unknown user: " + id);
        }
    }

    private String name(String id) {
        User u = users.get(id);
        return u != null ? u.getName() : id;
    }
}
