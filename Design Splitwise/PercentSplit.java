import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Each participant owes a percentage of the bill. Percents must add up to 100. */
public class PercentSplit implements SplitStrategy {

    @Override
    public Map<String, Double> computeShares(double totalAmount, List<String> participantIds, List<Double> values) {
        if (values == null || values.size() != participantIds.size()) {
            throw new IllegalArgumentException("Need one percent per participant");
        }

        double sumPct = 0;
        for (double v : values) {
            sumPct += v;
        }
        if (Math.abs(sumPct - 100.0) > 0.01) {
            throw new IllegalArgumentException("Percents must sum to 100, got " + sumPct);
        }

        Map<String, Double> shares = new LinkedHashMap<>();
        for (int i = 0; i < participantIds.size(); i++) {
            shares.put(participantIds.get(i), round2(totalAmount * values.get(i) / 100.0));
        }
        return shares;
    }

    private double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }
}
