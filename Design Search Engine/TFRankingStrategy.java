import java.util.List;
import java.util.Map;

/**
 * Term Frequency ranking: score = sum of keyword frequencies in the document.
 * Simple — a doc mentioning "java" 5 times ranks higher than one mentioning it once.
 */
class TFRankingStrategy implements RankingStrategy {

    @Override
    public double score(String docId, List<String> queryTokens, InvertedIndex index) {
        double totalScore = 0;
        for (String token : queryTokens) {
            Map<String, Integer> postings = index.getPostings(token);
            totalScore += postings.getOrDefault(docId, 0);
        }
        return totalScore;
    }
}
