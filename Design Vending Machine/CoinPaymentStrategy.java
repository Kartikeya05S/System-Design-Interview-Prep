import java.util.Map;

public class CoinPaymentStrategy implements PaymentStrategy {
    private final CashInventory cashInventory;
    private final Transaction transaction;

    public CoinPaymentStrategy(CashInventory cashInventory, Transaction transaction) {
        this.cashInventory = cashInventory;
        this.transaction = transaction;
    }

    @Override
    public void begin() {
        transaction.clear();
    }

    @Override
    public void acceptCoin(Coin coin) {
        transaction.addCoin(coin);
    }

    @Override
    public int getInsertedAmount() {
        return transaction.getInsertedAmount();
    }

    @Override
    public PaymentCheck check(int price) {
        int inserted = transaction.getInsertedAmount();
        if (inserted < price) {
            return PaymentCheck.insufficientFunds(inserted);
        }
        int change = inserted - price;
        if (change == 0) {
            return PaymentCheck.ok(inserted, 0, null);
        }
        Map<Coin, Integer> changePlan =
                cashInventory.computeChangeWithExtra(change, transaction.getInsertedCoins());
        if (changePlan == null) {
            return PaymentCheck.noChange(inserted, change);
        }
        return PaymentCheck.ok(inserted, change, changePlan);
    }

    @Override
    public void commit(PaymentCheck check) {
        cashInventory.addCoins(transaction.getInsertedCoins());
        if (check.getChangeAmount() > 0) {
            cashInventory.removeCoins(check.getChangePlan());
        }
    }

    @Override
    public void refund() {
    }

    public void loadFloat(Coin coin, int count) {
        if (count <= 0) {
            return;
        }
        for (int i = 0; i < count; i++) {
            cashInventory.addCoin(coin);
        }
    }
}
