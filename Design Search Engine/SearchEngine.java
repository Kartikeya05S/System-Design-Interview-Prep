import java.util.*;
import java.util.stream.Collectors;

/**
 * Orchestrator: indexes documents, executes queries, ranks results.
 * Uses InvertedIndex for fast lookup and RankingStrategy for scoring.
 */
class SearchEngine {

    private final Map<String, Document> documents;
    private final InvertedIndex index;
    private RankingStrategy rankingStrategy;

    SearchEngine(RankingStrategy rankingStrategy) {
        this.documents = new LinkedHashMap<>();
        this.index = new InvertedIndex();
        this.rankingStrategy = rankingStrategy;
    }

    /** Swap ranking algorithm at runtime. */
    void setRankingStrategy(RankingStrategy strategy) {
        this.rankingStrategy = strategy;
    }

    /** Add a document to the search engine — tokenizes and indexes it. */
    void addDocument(Document doc) {
        documents.put(doc.getId(), doc);
        index.addDocument(doc);
    }

    /**
     * Search for documents matching the query.
     * Returns results ranked by the current ranking strategy.
     */
    List<SearchResult> search(String query) {
        List<String> queryTokens = Tokenizer.tokenize(query);
        if (queryTokens.isEmpty()) return Collections.emptyList();

        // Collect all candidate document IDs that contain ANY query token
        Set<String> candidateIds = new HashSet<>();
        for (String token : queryTokens) {
            candidateIds.addAll(index.getPostings(token).keySet());
        }

        // Score each candidate and build results
        List<SearchResult> results = candidateIds.stream()
                .map(docId -> new SearchResult(
                        documents.get(docId),
                        rankingStrategy.score(docId, queryTokens, index)))
                .filter(r -> r.getScore() > 0)
                .sorted()
                .collect(Collectors.toList());

        return results;
    }

    int getDocumentCount() { return documents.size(); }
}
