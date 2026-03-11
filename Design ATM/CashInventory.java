import java.util.*;

public class CashInventory {
    private Map<Integer, Integer> denominations; // denomination -> count
    private static final int[] SUPPORTED_DENOMINATIONS = {100, 50, 20, 10};

    public CashInventory() {
        this.denominations = new HashMap<>();
        for (int denom : SUPPORTED_DENOMINATIONS) {
            denominations.put(denom, 0);
        }
    }

    public synchronized void addCash(int denomination, int count) {
        if (denominations.containsKey(denomination)) {
            denominations.put(denomination, denominations.get(denomination) + count);
        }
    }

    public synchronized boolean canDispense(double amount) {
        return getChange((int) amount).stream().mapToInt(Integer::intValue).sum() == (int) amount;
    }

    public synchronized void dispenseCash(double amount) throws Exception {
        List<Integer> change = getChange((int) amount);
        if (change.isEmpty() || change.stream().mapToInt(Integer::intValue).sum() != (int) amount) {
            throw new Exception("Cannot dispense exact amount");
        }

        // Deduct from inventory
        for (int bill : change) {
            denominations.put(bill, denominations.get(bill) - 1);
        }

        // Display dispensed bills
        System.out.println("[ATM DISPENSER] Dispensing: " + change);
    }

    private List<Integer> getChange(int amount) {
        List<Integer> change = new ArrayList<>();
        int[] denoms = Arrays.stream(SUPPORTED_DENOMINATIONS).boxed()
                .sorted(Collections.reverseOrder())
                .mapToInt(Integer::intValue)
                .toArray();

        for (int denom : denoms) {
            while (amount >= denom && denominations.get(denom) > 0) {
                change.add(denom);
                amount -= denom;
            }
        }

        return amount == 0 ? change : new ArrayList<>();
    }

    public synchronized void displayInventory() {
        System.out.println("[ATM INVENTORY]");
        for (int denom : SUPPORTED_DENOMINATIONS) {
            System.out.println("  $" + denom + " bills: " + denominations.get(denom));
        }
    }

    public synchronized double getTotalCash() {
        double total = 0;
        for (Map.Entry<Integer, Integer> entry : denominations.entrySet()) {
            total += entry.getKey() * entry.getValue();
        }
        return total;
    }
}
