/**
 * Records a single inventory transaction (add, remove, update, etc).
 * Immutable once created for auditability.
 */
public class InventoryTransaction {
    private String transactionId;
    private String productId;
    private String warehouseId;
    private TransactionType type;
    private int quantity;
    private long timestamp;
    private String description;

    public InventoryTransaction(String transactionId, String productId, String warehouseId,
                                TransactionType type, int quantity, String description) {
        this.transactionId = transactionId;
        this.productId = productId;
        this.warehouseId = warehouseId;
        this.type = type;
        this.quantity = quantity;
        this.timestamp = System.currentTimeMillis();
        this.description = description;
    }

    public String getTransactionId() {
        return transactionId;
    }

    public String getProductId() {
        return productId;
    }

    public String getWarehouseId() {
        return warehouseId;
    }

    public TransactionType getType() {
        return type;
    }

    public int getQuantity() {
        return quantity;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public String getDescription() {
        return description;
    }

    @Override
    public String toString() {
        return "InventoryTransaction{" +
                "transactionId='" + transactionId + '\'' +
                ", productId='" + productId + '\'' +
                ", warehouseId='" + warehouseId + '\'' +
                ", type=" + type +
                ", quantity=" + quantity +
                ", timestamp=" + timestamp +
                '}';
    }
}
