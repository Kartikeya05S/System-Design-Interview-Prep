import java.util.List;
import java.util.Map;

/**
 * Strategy pattern: how an expense is divided among its participants.
 * Each implementation returns "userId -> amount owed" and must sum to the total.
 *
 * `values` carries the extra input a strategy needs (exact amounts or percents);
 * EQUAL ignores it.
 */
public interface SplitStrategy {
    Map<String, Double> computeShares(double totalAmount, List<String> participantIds, List<Double> values);
}
