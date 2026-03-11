/**
 * Batch operation request for efficient bulk stock updates.
 * Reduces overhead of multiple synchronized calls by grouping operations.
 */
public class BatchStockOperation {
    public enum OperationType {
        ADD, REMOVE, UPDATE
    }

    private String productId;
    private String warehouseId;
    private OperationType operationType;
    private int quantity;
    private String reason;

    public BatchStockOperation(String productId, String warehouseId, OperationType operationType,
                             int quantity, String reason) {
        this.productId = productId;
        this.warehouseId = warehouseId;
        this.operationType = operationType;
        this.quantity = quantity;
        this.reason = reason;
    }

    public String getProductId() {
        return productId;
    }

    public String getWarehouseId() {
        return warehouseId;
    }

    public OperationType getOperationType() {
        return operationType;
    }

    public int getQuantity() {
        return quantity;
    }

    public String getReason() {
        return reason;
    }
}
