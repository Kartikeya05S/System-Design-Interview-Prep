/**
 * Exception thrown when trying to shorten an already shortened URL
 */
public class URLAlreadyShortened extends Exception {
    public URLAlreadyShortened(String message) {
        super(message);
    }
}
