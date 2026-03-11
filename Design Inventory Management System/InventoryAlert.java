/**
 * Represents an inventory alert when stock goes below minimum threshold.
 * Optimized for efficient status tracking and updates.
 */
public class InventoryAlert {
    private final String alertId;
    private final String productId;
    private final String warehouseId;
    private volatile int currentStock;
    private volatile int minimumThreshold;
    private final long createdAt;
    private volatile boolean acknowledged;
    private volatile long acknowledgedAt;

    public InventoryAlert(String alertId, String productId, String warehouseId,
                         int currentStock, int minimumThreshold) {
        this.alertId = alertId;
        this.productId = productId;
        this.warehouseId = warehouseId;
        this.currentStock = currentStock;
        this.minimumThreshold = minimumThreshold;
        this.createdAt = System.currentTimeMillis();
        this.acknowledged = false;
        this.acknowledgedAt = 0;
    }

    public String getAlertId() {
        return alertId;
    }

    public String getProductId() {
        return productId;
    }

    public String getWarehouseId() {
        return warehouseId;
    }

    public int getCurrentStock() {
        return currentStock;
    }

    public void setCurrentStock(int currentStock) {
        this.currentStock = currentStock;
    }

    public int getMinimumThreshold() {
        return minimumThreshold;
    }

    public void setMinimumThreshold(int minimumThreshold) {
        this.minimumThreshold = minimumThreshold;
    }

    public long getCreatedAt() {
        return createdAt;
    }

    public boolean isAcknowledged() {
        return acknowledged;
    }

    public long getAcknowledgedAt() {
        return acknowledgedAt;
    }

    public void acknowledge() {
        this.acknowledged = true;
        this.acknowledgedAt = System.currentTimeMillis();
    }

    /**
     * Get the duration the alert has been active (in milliseconds)
     */
    public long getActiveDuration() {
        return System.currentTimeMillis() - createdAt;
    }

    /**
     * Check if stock is still low
     */
    public boolean isStillLow() {
        return currentStock < minimumThreshold;
    }

    @Override
    public String toString() {
        return "InventoryAlert{" +
                "alertId='" + alertId + '\'' +
                ", productId='" + productId + '\'' +
                ", warehouseId='" + warehouseId + '\'' +
                ", currentStock=" + currentStock +
                ", minimumThreshold=" + minimumThreshold +
                ", acknowledged=" + acknowledged +
                '}';
    }
}
