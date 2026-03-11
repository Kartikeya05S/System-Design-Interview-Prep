import java.util.Collections;
import java.util.EnumMap;
import java.util.Map;

public class Transaction {
    private final EnumMap<Coin, Integer> insertedCoins = new EnumMap<>(Coin.class);
    private int insertedAmount;
    private String selectedCode;

    public Transaction() {
        for (Coin coin : Coin.values()) {
            insertedCoins.put(coin, 0);
        }
        insertedAmount = 0;
    }

    public void addCoin(Coin coin) {
        insertedCoins.put(coin, insertedCoins.get(coin) + 1);
        insertedAmount += coin.getValue();
    }

    public int getInsertedAmount() {
        return insertedAmount;
    }

    public Map<Coin, Integer> getInsertedCoins() {
        return Collections.unmodifiableMap(insertedCoins);
    }

    public void setSelectedCode(String code) {
        this.selectedCode = code;
    }

    public String getSelectedCode() {
        return selectedCode;
    }

    public void clear() {
        for (Coin coin : Coin.values()) {
            insertedCoins.put(coin, 0);
        }
        insertedAmount = 0;
        selectedCode = null;
    }
}
