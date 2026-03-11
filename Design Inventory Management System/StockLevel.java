/**
 * Represents the stock level of a product in a specific warehouse.
 * Optimized for concurrent access and efficient comparisons.
 */
public class StockLevel {
    private final String productId;
    private final String warehouseId;
    private volatile int quantity;
    private volatile int minimumThreshold;
    private volatile long lastUpdated;

    public StockLevel(String productId, String warehouseId, int initialQuantity, int minimumThreshold) {
        this.productId = productId;
        this.warehouseId = warehouseId;
        this.quantity = initialQuantity;
        this.minimumThreshold = minimumThreshold;
        this.lastUpdated = System.currentTimeMillis();
    }

    public String getProductId() {
        return productId;
    }

    public String getWarehouseId() {
        return warehouseId;
    }

    public int getQuantity() {
        return quantity;
    }

    public void setQuantity(int quantity) {
        this.quantity = quantity;
        this.lastUpdated = System.currentTimeMillis();
    }

    public int getMinimumThreshold() {
        return minimumThreshold;
    }

    public void setMinimumThreshold(int minimumThreshold) {
        this.minimumThreshold = minimumThreshold;
    }

    public long getLastUpdated() {
        return lastUpdated;
    }

    /**
     * Optimized: Uses volatile variable comparison instead of subtraction
     */
    public boolean isLowStock() {
        return quantity < minimumThreshold;
    }

    /**
     * Optimized: Direct calculation without intermediate objects
     */
    public int getStockAboveMinimum() {
        int diff = quantity - minimumThreshold;
        return diff > 0 ? diff : 0;
    }
    
    /**
     * Get percentage of minimum threshold
     */
    public double getThresholdPercentage() {
        if (minimumThreshold == 0) return quantity > 0 ? 100 : 0;
        return (double) quantity / minimumThreshold * 100;
    }

    @Override
    public String toString() {
        return "StockLevel{" +
                "productId='" + productId + '\'' +
                ", warehouseId='" + warehouseId + '\'' +
                ", quantity=" + quantity +
                ", minimumThreshold=" + minimumThreshold +
                ", lowStock=" + isLowStock() +
                '}';
    }
}
