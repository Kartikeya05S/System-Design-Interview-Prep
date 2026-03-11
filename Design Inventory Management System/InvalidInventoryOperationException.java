/**
 * Exception thrown when invalid inventory operation parameters are provided.
 */
public class InvalidInventoryOperationException extends RuntimeException {
    private String operation;
    private String reason;

    public InvalidInventoryOperationException(String operation, String reason) {
        super(String.format("Invalid inventory operation: %s. Reason: %s", operation, reason));
        this.operation = operation;
        this.reason = reason;
    }

    public String getOperation() {
        return operation;
    }

    public String getReason() {
        return reason;
    }
}
