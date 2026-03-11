/**
 * Exception thrown when there is insufficient stock for an operation.
 */
public class InsufficientStockException extends RuntimeException {
    private String productId;
    private String warehouseId;
    private int available;
    private int required;

    public InsufficientStockException(String productId, String warehouseId, int available, int required) {
        super(String.format("Insufficient stock for product %s in warehouse %s. Available: %d, Required: %d",
                productId, warehouseId, available, required));
        this.productId = productId;
        this.warehouseId = warehouseId;
        this.available = available;
        this.required = required;
    }

    public String getProductId() {
        return productId;
    }

    public String getWarehouseId() {
        return warehouseId;
    }

    public int getAvailable() {
        return available;
    }

    public int getRequired() {
        return required;
    }
}
