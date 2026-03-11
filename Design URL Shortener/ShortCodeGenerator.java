/**
 * Generates unique short codes for URLs
 * Uses base62 encoding for efficient short code generation
 */
public class ShortCodeGenerator {
    private static final String BASE62_CHARS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    private static final int BASE62 = 62;
    private static long counter = 1000;

    /**
     * Generate a unique short code based on counter and hash
     * This ensures uniqueness and is sequential
     */
    public static synchronized String generateShortCode() {
        long timestamp = System.currentTimeMillis();
        long uniqueValue = counter++; // Incrementing counter ensures uniqueness

        // Combine timestamp and counter for additional randomness
        long combined = (timestamp << 20) | (uniqueValue & 0xFFFFF);

        return encodeBase62(combined);
    }

    /**
     * Convert a long number to base62 string
     */
    private static String encodeBase62(long num) {
        if (num == 0) {
            return "0";
        }

        StringBuilder sb = new StringBuilder();
        while (num > 0) {
            sb.append(BASE62_CHARS.charAt((int) (num % BASE62)));
            num /= BASE62;
        }

        return sb.reverse().toString();
    }

    /**
     * Decode a base62 string to long (for validation purposes)
     */
    public static long decodeBase62(String code) {
        long result = 0;
        for (char c : code.toCharArray()) {
            result = result * BASE62 + BASE62_CHARS.indexOf(c);
        }
        return result;
    }

    /**
     * Validate if a custom alias follows naming conventions
     * Allowed: alphanumeric and hyphens, 1-20 characters
     */
    public static boolean isValidAlias(String alias) {
        if (alias == null || alias.isEmpty() || alias.length() > 20) {
            return false;
        }
        return alias.matches("^[a-zA-Z0-9-]+$");
    }
}
