import java.util.ArrayList;
import java.util.List;

/**
 * Trie (Prefix Tree) data structure for efficient prefix matching.
 * Used to store and search words/suggestions based on prefixes.
 */
class Trie {
    private TrieNode root;
    
    public Trie() {
        this.root = new TrieNode(' '); // Root node with space character
    }
    
    /**
     * Insert a word into the Trie
     * Time Complexity: O(m) where m is the length of the word
     */
    public void insert(String word) {
        if (word == null || word.isEmpty()) return;
        
        TrieNode current = root;
        for (char ch : word.toLowerCase().toCharArray()) {
            current.children.putIfAbsent(ch, new TrieNode(ch));
            current = current.children.get(ch);
        }
        current.isEndOfWord = true;
        current.word = word.toLowerCase();
    }
    
    /**
     * Search for all words that start with the given prefix
     * Time Complexity: O(m + n) where m is prefix length, n is number of matches
     */
    public List<String> searchPrefix(String prefix) {
        List<String> results = new ArrayList<>();
        if (prefix == null || prefix.isEmpty()) return results;
        
        TrieNode current = root;
        // Navigate to the node representing the prefix
        for (char ch : prefix.toLowerCase().toCharArray()) {
            if (!current.children.containsKey(ch)) {
                return results; // Prefix not found
            }
            current = current.children.get(ch);
        }
        
        // Collect all words from this node onwards
        collectWords(current, results);
        return results;
    }
    
    /**
     * Recursively collect all words from a given node
     */
    private void collectWords(TrieNode node, List<String> results) {
        if (node == null) return;
        
        if (node.isEndOfWord && node.word != null) {
            results.add(node.word);
        }
        
        for (TrieNode child : node.children.values()) {
            collectWords(child, results);
        }
    }
    
    /**
     * Check if a word exists in the Trie
     */
    public boolean contains(String word) {
        if (word == null || word.isEmpty()) return false;
        
        TrieNode current = root;
        for (char ch : word.toLowerCase().toCharArray()) {
            if (!current.children.containsKey(ch)) {
                return false;
            }
            current = current.children.get(ch);
        }
        return current.isEndOfWord;
    }
}

