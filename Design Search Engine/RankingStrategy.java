import java.util.List;

/**
 * Strategy Pattern — swap ranking algorithms without touching SearchEngine.
 * Each implementation scores a document against a list of query keywords.
 */
interface RankingStrategy {
    double score(String docId, List<String> queryTokens, InvertedIndex index);
}
