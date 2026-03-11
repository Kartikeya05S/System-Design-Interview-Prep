import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

public class CashInventory {
    private final EnumMap<Coin, Integer> coinCounts = new EnumMap<>(Coin.class);

    public CashInventory() {
        for (Coin coin : Coin.values()) {
            coinCounts.put(coin, 0);
        }
    }

    public void addCoin(Coin coin) {
        coinCounts.put(coin, getCount(coin) + 1);
    }

    public void addCoins(Map<Coin, Integer> coins) {
        if (coins == null) {
            return;
        }
        for (Map.Entry<Coin, Integer> entry : coins.entrySet()) {
            int count = entry.getValue() == null ? 0 : entry.getValue();
            if (count <= 0) {
                continue;
            }
            coinCounts.put(entry.getKey(), getCount(entry.getKey()) + count);
        }
    }

    public void removeCoins(Map<Coin, Integer> coins) {
        if (coins == null) {
            return;
        }
        for (Map.Entry<Coin, Integer> entry : coins.entrySet()) {
            int count = entry.getValue() == null ? 0 : entry.getValue();
            if (count <= 0) {
                continue;
            }
            int current = getCount(entry.getKey());
            if (current < count) {
                throw new IllegalStateException("Insufficient coins for change.");
            }
            coinCounts.put(entry.getKey(), current - count);
        }
    }

    public boolean canMakeChange(int amount) {
        return computeChange(amount) != null;
    }

    public Map<Coin, Integer> computeChange(int amount) {
        return computeChangeFromCounts(amount, coinCounts);
    }

    public Map<Coin, Integer> computeChangeWithExtra(int amount, Map<Coin, Integer> extraCoins) {
        if (extraCoins == null || extraCoins.isEmpty()) {
            return computeChange(amount);
        }
        EnumMap<Coin, Integer> combined = new EnumMap<>(Coin.class);
        for (Coin coin : Coin.values()) {
            combined.put(coin, getCount(coin));
        }
        for (Map.Entry<Coin, Integer> entry : extraCoins.entrySet()) {
            int count = entry.getValue() == null ? 0 : entry.getValue();
            if (count <= 0) {
                continue;
            }
            combined.put(entry.getKey(), combined.get(entry.getKey()) + count);
        }
        return computeChangeFromCounts(amount, combined);
    }

    public Map<Coin, Integer> getCoinCounts() {
        return Collections.unmodifiableMap(coinCounts);
    }

    private int getCount(Coin coin) {
        return coinCounts.getOrDefault(coin, 0);
    }

    private List<Coin> getSortedCoinsDesc() {
        List<Coin> coins = new ArrayList<>();
        Collections.addAll(coins, Coin.values());
        coins.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
        return coins;
    }

    private Map<Coin, Integer> computeChangeFromCounts(int amount, Map<Coin, Integer> counts) {
        if (amount < 0) {
            return null;
        }
        EnumMap<Coin, Integer> plan = new EnumMap<>(Coin.class);
        for (Coin coin : Coin.values()) {
            plan.put(coin, 0);
        }
        int remaining = amount;
        for (Coin coin : getSortedCoinsDesc()) {
            int coinValue = coin.getValue();
            int available = counts.getOrDefault(coin, 0);
            int needed = remaining / coinValue;
            int use = Math.min(available, needed);
            if (use > 0) {
                plan.put(coin, use);
                remaining -= use * coinValue;
            }
        }
        if (remaining != 0) {
            return null;
        }
        return plan;
    }
}
