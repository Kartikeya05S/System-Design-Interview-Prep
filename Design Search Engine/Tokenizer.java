import java.util.*;

/**
 * Splits text into normalized tokens.
 * Handles: lowercase, punctuation stripping, whitespace splitting.
 */
class Tokenizer {

    /** Returns a list of lowercase tokens (preserves duplicates for frequency counting). */
    static List<String> tokenize(String text) {
        if (text == null || text.isEmpty()) return Collections.emptyList();
        String[] words = text.toLowerCase()
                .replaceAll("[^a-z0-9\\s]", "")   // strip punctuation
                .split("\\s+");                     // split on whitespace
        List<String> tokens = new ArrayList<>();
        for (String w : words) {
            if (!w.isEmpty()) tokens.add(w);
        }
        return tokens;
    }
}
