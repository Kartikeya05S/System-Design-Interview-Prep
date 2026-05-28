import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Split the bill evenly. The last participant absorbs any rounding remainder. */
public class EqualSplit implements SplitStrategy {

    @Override
    public Map<String, Double> computeShares(double totalAmount, List<String> participantIds, List<Double> values) {
        if (participantIds == null || participantIds.isEmpty()) {
            throw new IllegalArgumentException("At least one participant is required");
        }

        Map<String, Double> shares = new LinkedHashMap<>();
        int n = participantIds.size();
        double each = round2(totalAmount / n);

        double assigned = 0;
        for (int i = 0; i < n; i++) {
            double share = (i == n - 1) ? round2(totalAmount - assigned) : each;
            shares.put(participantIds.get(i), share);
            assigned += share;
        }
        return shares;
    }

    private double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
