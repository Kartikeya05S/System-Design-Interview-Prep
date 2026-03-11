import java.util.List;
import java.util.Map;

/**
 * TF-IDF ranking: score = sum of TF × IDF for each query keyword.
 *
 * TF  = frequency of word in THIS document
 * IDF = log(totalDocs / docsContainingWord)
 *
 * Words that appear in fewer documents get higher weight (more discriminating).
 * "the" appears everywhere → low IDF → low score contribution.
 * "quantum" appears rarely → high IDF → high score contribution.
 */
class TFIDFRankingStrategy implements RankingStrategy {

    @Override
    public double score(String docId, List<String> queryTokens, InvertedIndex index) {
        double totalScore = 0;
        int totalDocs = index.getTotalDocuments();

        for (String token : queryTokens) {
            Map<String, Integer> postings = index.getPostings(token);
            int tf = postings.getOrDefault(docId, 0);
            if (tf == 0) continue;

            int df = index.getDocumentFrequency(token);
            double idf = Math.log((double) totalDocs / df);
            totalScore += tf * idf;
        }
        return totalScore;
    }
}
