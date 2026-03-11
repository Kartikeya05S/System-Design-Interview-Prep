import java.util.*;

/**
 * Core data structure: maps each word to the documents containing it
 * and the frequency of that word in each document.
 *
 * Structure:  word → { docId → frequency }
 *
 * Example after indexing "java is great" in doc1 and "java rocks" in doc2:
 *   "java"  → { doc1: 1, doc2: 1 }
 *   "is"    → { doc1: 1 }
 *   "great" → { doc1: 1 }
 *   "rocks" → { doc2: 1 }
 */
class InvertedIndex {

    // word → { docId → frequency }
    private final Map<String, Map<String, Integer>> index;
    private int totalDocuments;

    InvertedIndex() {
        this.index = new HashMap<>();
        this.totalDocuments = 0;
    }

    /** Index a document's content — tokenize and record frequencies. */
    void addDocument(Document doc) {
        List<String> tokens = Tokenizer.tokenize(doc.getContent());
        for (String token : tokens) {
            index.computeIfAbsent(token, k -> new HashMap<>())
                 .merge(doc.getId(), 1, Integer::sum);
        }
        totalDocuments++;
    }

    /** Get { docId → frequency } for a word, or empty map if word not found. */
    Map<String, Integer> getPostings(String word) {
        return index.getOrDefault(word.toLowerCase(), Collections.emptyMap());
    }

    /** How many documents contain this word (needed for IDF). */
    int getDocumentFrequency(String word) {
        return getPostings(word).size();
    }

    int getTotalDocuments() { return totalDocuments; }
}
