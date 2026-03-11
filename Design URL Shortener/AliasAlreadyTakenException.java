/**
 * Exception thrown when a custom alias is already taken
 */
public class AliasAlreadyTakenException extends Exception {
    public AliasAlreadyTakenException(String message) {
        super(message);
    }
}
