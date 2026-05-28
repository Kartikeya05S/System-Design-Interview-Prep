import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Each participant owes an exact amount. The amounts must add up to the total. */
public class ExactSplit implements SplitStrategy {

    @Override
    public Map<String, Double> computeShares(double totalAmount, List<String> participantIds, List<Double> values) {
        if (values == null || values.size() != participantIds.size()) {
            throw new IllegalArgumentException("Need one exact amount per participant");
        }

        double sum = 0;
        for (double v : values) {
            sum += v;
        }
        if (Math.abs(sum - totalAmount) > 0.01) {
            throw new IllegalArgumentException("Exact amounts (" + sum + ") must sum to total (" + totalAmount + ")");
        }

        Map<String, Double> shares = new LinkedHashMap<>();
        for (int i = 0; i < participantIds.size(); i++) {
            shares.put(participantIds.get(i), values.get(i));
        }
        return shares;
    }
}
