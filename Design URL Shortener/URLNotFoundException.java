/**
 * Exception thrown when short URL is not found or has expired
 */
public class URLNotFoundException extends Exception {
    public URLNotFoundException(String message) {
        super(message);
    }
}
