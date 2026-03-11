/**
 * Validates URL format to ensure correctness
 */
public class URLValidator {

    /**
     * Validate if the provided string is a valid URL
     */
    public static boolean isValidURL(String url) {
        if (url == null || url.isEmpty()) {
            return false;
        }

        // Basic URL validation: must contain protocol and domain
        String urlPattern = "^(https?://)?([a-zA-Z0-9-]+\\.)+[a-zA-Z]{2,}(/[^\\s]*)?$";
        return url.matches(urlPattern);
    }

    /**
     * Normalize URL by adding protocol if missing
     */
    public static String normalizeURL(String url) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            return "https://" + url;
        }
        return url;
    }

    /**
     * Check if URL is already shortened (contains short code)
     */
    public static boolean isAlreadyShortened(String url) {
        // A simple heuristic: if URL is very short or matches a short URL pattern
        return url.length() < 20 && url.matches("^[a-zA-Z0-9-]+$");
    }
}
