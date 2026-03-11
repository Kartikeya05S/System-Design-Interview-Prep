import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * AutocompleteService provides search autocomplete functionality.
 * It uses a Trie for efficient prefix matching and maintains
 * a frequency map for ranking suggestions.
 */
class AutocompleteService {
    private Trie trie;
    private Map<String, Integer> wordFrequency; // Track how often words are searched
    
    public AutocompleteService() {
        this.trie = new Trie();
        this.wordFrequency = new HashMap<>();
    }
    
    /**
     * Add a word to the autocomplete dictionary
     */
    public void addWord(String word) {
        if (word == null || word.isEmpty()) return;
        trie.insert(word);
        wordFrequency.putIfAbsent(word.toLowerCase(), 0);
    }
    
    /**
     * Get autocomplete suggestions for a given prefix
     * Results are sorted by frequency (most searched first)
     * 
     * @param prefix The search prefix
     * @param maxResults Maximum number of suggestions to return
     * @return List of autocomplete suggestions
     */
    public List<String> getSuggestions(String prefix, int maxResults) {
        if (prefix == null || prefix.isEmpty()) {
            return new ArrayList<>();
        }
        
        List<String> suggestions = trie.searchPrefix(prefix);
        
        // Sort by frequency (descending), then alphabetically
        suggestions.sort((a, b) -> {
            int freqA = wordFrequency.getOrDefault(a, 0);
            int freqB = wordFrequency.getOrDefault(b, 0);
            if (freqA != freqB) {
                return Integer.compare(freqB, freqA); // Higher frequency first
            }
            return a.compareTo(b); // Alphabetical if same frequency
        });
        
        // Return top N results
        return suggestions.size() > maxResults 
            ? suggestions.subList(0, maxResults) 
            : suggestions;
    }
    
    /**
     * Record that a word was selected/searched (for ranking)
     */
    public void recordSelection(String word) {
        if (word == null || word.isEmpty()) return;
        wordFrequency.put(word.toLowerCase(), 
                         wordFrequency.getOrDefault(word.toLowerCase(), 0) + 1);
    }
    
    /**
     * Pre-populate the service with a list of words
     */
    public void initializeDictionary(List<String> words) {
        if (words == null) return;
        for (String word : words) {
            addWord(word);
        }
    }
}

