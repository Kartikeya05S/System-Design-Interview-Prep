import java.util.HashMap;
import java.util.Map;

/**
 * TrieNode represents a single node in the Trie data structure.
 * Each node stores:
 * - A character
 * - Children nodes (for next characters)
 * - Whether this node marks the end of a word
 * - The full word (if it's an end node)
 */
class TrieNode {
    char character;
    Map<Character, TrieNode> children;
    boolean isEndOfWord;
    String word; // Store the complete word at the end node
    
    TrieNode(char character) {
        this.character = character;
        this.children = new HashMap<>();
        this.isEndOfWord = false;
        this.word = null;
    }
}

