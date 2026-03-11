/** A document paired with its relevance score for a given query. */
class SearchResult implements Comparable<SearchResult> {

    private final Document document;
    private final double score;

    SearchResult(Document document, double score) {
        this.document = document;
        this.score = score;
    }

    Document getDocument() { return document; }
    double getScore() { return score; }

    /** Higher score = higher rank (descending order). */
    @Override
    public int compareTo(SearchResult other) {
        return Double.compare(other.score, this.score);
    }

    @Override
    public String toString() {
        return String.format("  %.4f  %s", score, document);
    }
}
