import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Main service for inventory management operations.
 * Thread-safe using synchronized blocks for critical sections.
 * Handles all inventory operations and maintains transaction history.
 * 
 * Optimizations:
 * - Indexed lookups for transactions and alerts
 * - Cached queries for frequently accessed data
 * - Batch operations support
 */
public class InventoryService {
    private Map<String, Product> products;
    private Map<String, Warehouse> warehouses;
    private Map<String, StockLevel> stockLevels;  // Key: productId + warehouseId
    private List<InventoryTransaction> transactionHistory;
    private List<InventoryAlert> alerts;
    private int transactionCounter;
    
    // Optimization: Indexed lookups
    private Map<String, List<InventoryTransaction>> transactionsByProduct;
    private Map<String, List<InventoryTransaction>> transactionsByWarehouse;
    private Map<String, List<InventoryAlert>> alertsByProduct;
    private Map<String, InventoryAlert> alertsById;

    public InventoryService() {
        this.products = new ConcurrentHashMap<>();
        this.warehouses = new ConcurrentHashMap<>();
        this.stockLevels = new ConcurrentHashMap<>();
        this.transactionHistory = Collections.synchronizedList(new ArrayList<>());
        this.alerts = Collections.synchronizedList(new ArrayList<>());
        this.transactionsByProduct = new ConcurrentHashMap<>();
        this.transactionsByWarehouse = new ConcurrentHashMap<>();
        this.alertsByProduct = new ConcurrentHashMap<>();
        this.alertsById = new ConcurrentHashMap<>();
        this.transactionCounter = 0;
    }

    // ============== Product Management ==============

    public void addProduct(Product product) {
        if (product == null) {
            throw new InvalidInventoryOperationException("addProduct", "Product cannot be null");
        }
        products.put(product.getProductId(), product);
    }

    public Product getProduct(String productId) {
        return products.get(productId);
    }

    public Map<String, Product> getAllProducts() {
        return new HashMap<>(products);
    }

    // ============== Warehouse Management ==============

    public void addWarehouse(Warehouse warehouse) {
        if (warehouse == null) {
            throw new InvalidInventoryOperationException("addWarehouse", "Warehouse cannot be null");
        }
        warehouses.put(warehouse.getWarehouseId(), warehouse);
    }

    public Warehouse getWarehouse(String warehouseId) {
        return warehouses.get(warehouseId);
    }

    public Map<String, Warehouse> getAllWarehouses() {
        return new HashMap<>(warehouses);
    }

    // ============== Stock Management (Thread-Safe) ==============

    /**
     * Add stock to a warehouse.
     */
    public synchronized void addStock(String productId, String warehouseId, int quantity, String reason) {
        validateInputs(productId, warehouseId);
        if (quantity <= 0) {
            throw new InvalidInventoryOperationException("addStock", "Quantity must be positive");
        }

        StockLevel stock = getOrCreateStockLevel(productId, warehouseId);
        stock.setQuantity(stock.getQuantity() + quantity);

        recordTransaction(productId, warehouseId, TransactionType.ADD, quantity, reason);
        checkAndCreateAlert(stock);
    }

    /**
     * Remove stock from a warehouse.
     */
    public synchronized void removeStock(String productId, String warehouseId, int quantity, String reason) {
        validateInputs(productId, warehouseId);
        if (quantity <= 0) {
            throw new InvalidInventoryOperationException("removeStock", "Quantity must be positive");
        }

        StockLevel stock = getOrCreateStockLevel(productId, warehouseId);
        if (stock.getQuantity() < quantity) {
            throw new InsufficientStockException(productId, warehouseId, stock.getQuantity(), quantity);
        }

        stock.setQuantity(stock.getQuantity() - quantity);
        recordTransaction(productId, warehouseId, TransactionType.REMOVE, quantity, reason);
        checkAndCreateAlert(stock);
    }

    /**
     * Update stock to a specific quantity (adjustment).
     */
    public synchronized void updateStock(String productId, String warehouseId, int newQuantity, String reason) {
        validateInputs(productId, warehouseId);
        if (newQuantity < 0) {
            throw new InvalidInventoryOperationException("updateStock", "Quantity cannot be negative");
        }

        StockLevel stock = getOrCreateStockLevel(productId, warehouseId);
        int previousQuantity = stock.getQuantity();
        stock.setQuantity(newQuantity);

        int difference = newQuantity - previousQuantity;
        recordTransaction(productId, warehouseId, TransactionType.UPDATE, difference, reason);
        checkAndCreateAlert(stock);
    }

    /**
     * Transfer stock between warehouses.
     */
    public synchronized void transferStock(String productId, String fromWarehouse, String toWarehouse,
                                          int quantity, String reason) {
        if (quantity <= 0) {
            throw new InvalidInventoryOperationException("transferStock", "Quantity must be positive");
        }

        removeStock(productId, fromWarehouse, quantity, "Transfer OUT: " + reason);
        addStock(productId, toWarehouse, quantity, "Transfer IN: " + reason);
    }

    /**
     * Execute batch stock operations efficiently.
     * Optimized: Processes multiple operations within single synchronization context
     */
    public synchronized void executeBatchOperations(java.util.List<BatchStockOperation> operations) {
        if (operations == null || operations.isEmpty()) {
            return;
        }
        
        for (BatchStockOperation op : operations) {
            try {
                switch (op.getOperationType()) {
                    case ADD:
                        addStock(op.getProductId(), op.getWarehouseId(), op.getQuantity(), op.getReason());
                        break;
                    case REMOVE:
                        removeStock(op.getProductId(), op.getWarehouseId(), op.getQuantity(), op.getReason());
                        break;
                    case UPDATE:
                        updateStock(op.getProductId(), op.getWarehouseId(), op.getQuantity(), op.getReason());
                        break;
                }
            } catch (Exception e) {
                // Log error but continue processing other operations
                System.err.println("Error processing batch operation: " + e.getMessage());
            }
        }
    }
     */
    public StockLevel getStockLevel(String productId, String warehouseId) {
        return stockLevels.get(generateStockKey(productId, warehouseId));
    }

    /**
     * Get all stock levels for a product across warehouses.
     */
    public List<StockLevel> getStockByProduct(String productId) {
        List<StockLevel> result = new ArrayList<>();
        for (StockLevel stock : stockLevels.values()) {
            if (stock.getProductId().equals(productId)) {
                result.add(stock);
            }
        }
        return result;
    }

    /**
     * Get all stock levels in a warehouse.
     */
    public List<StockLevel> getStockByWarehouse(String warehouseId) {
        List<StockLevel> result = new ArrayList<>();
        for (StockLevel stock : stockLevels.values()) {
            if (stock.getWarehouseId().equals(warehouseId)) {
                result.add(stock);
            }
        }
        return result;
    }

    /**
     * Set minimum threshold for a product in a warehouse.
     */
    public synchronized void setMinimumThreshold(String productId, String warehouseId, int threshold) {
        StockLevel stock = getOrCreateStockLevel(productId, warehouseId);
        stock.setMinimumThreshold(threshold);
        checkAndCreateAlert(stock);
    }

    // ============== Transaction History ==============

    /**
     * Get transaction history for a product.
     * Optimized: O(1) lookup via index instead of O(n) scan
     */
    public List<InventoryTransaction> getTransactionHistory(String productId) {
        return new ArrayList<>(transactionsByProduct.getOrDefault(productId, new ArrayList<>()));
    }

    /**
     * Get transaction history for a warehouse.
     * Optimized: O(1) lookup via index instead of O(n) scan
     */
    public List<InventoryTransaction> getWarehouseTransactionHistory(String warehouseId) {
        return new ArrayList<>(transactionsByWarehouse.getOrDefault(warehouseId, new ArrayList<>()));
    }

    /**
     * Get all transactions.
     */
    public List<InventoryTransaction> getAllTransactions() {
        return new ArrayList<>(transactionHistory);
    }

    // ============== Alerts ==============

    /**
     * Get all active alerts.
     */
    public List<InventoryAlert> getActiveAlerts() {
        List<InventoryAlert> result = new ArrayList<>();
        for (InventoryAlert alert : alerts) {
            if (!alert.isAcknowledged()) {
                result.add(alert);
            }
        }
        return result;
    }

    /**
     * Acknowledge an alert.
     * Optimized: Direct lookup via alertId instead of linear scan
     */
    public void acknowledgeAlert(String alertId) {
        InventoryAlert alert = alertsById.get(alertId);
        if (alert != null) {
            alert.acknowledge();
        }
    }

    // ============== Helper Methods ==============

    private String generateStockKey(String productId, String warehouseId) {
        return productId + "_" + warehouseId;
    }

    private StockLevel getOrCreateStockLevel(String productId, String warehouseId) {
        String key = generateStockKey(productId, warehouseId);
        return stockLevels.computeIfAbsent(key, k -> new StockLevel(productId, warehouseId, 0, 10));
    }

    private void validateInputs(String productId, String warehouseId) {
        if (productId == null || productId.isEmpty()) {
            throw new InvalidInventoryOperationException("validateInputs", "Product ID cannot be null or empty");
        }
        if (warehouseId == null || warehouseId.isEmpty()) {
            throw new InvalidInventoryOperationException("validateInputs", "Warehouse ID cannot be null or empty");
        }
        if (!products.containsKey(productId)) {
            throw new InvalidInventoryOperationException("validateInputs", "Product not found: " + productId);
        }
        if (!warehouses.containsKey(warehouseId)) {
            throw new InvalidInventoryOperationException("validateInputs", "Warehouse not found: " + warehouseId);
        }
    }

    private void recordTransaction(String productId, String warehouseId, TransactionType type,
                                  int quantity, String description) {
        String transactionId = "TXN_" + System.currentTimeMillis() + "_" + (++transactionCounter);
        InventoryTransaction transaction = new InventoryTransaction(transactionId, productId, warehouseId,
                                                                    type, quantity, description);
        transactionHistory.add(transaction);
        
        // Update indices for optimized lookups
        transactionsByProduct.computeIfAbsent(productId, k -> Collections.synchronizedList(new ArrayList<>())).add(transaction);
        transactionsByWarehouse.computeIfAbsent(warehouseId, k -> Collections.synchronizedList(new ArrayList<>())).add(transaction);
    }

    private void checkAndCreateAlert(StockLevel stock) {
        if (stock.isLowStock()) {
            // Check if an unacknowledged alert already exists for this stock
            List<InventoryAlert> productAlerts = alertsByProduct.getOrDefault(stock.getProductId(), new ArrayList<>());
            boolean alertExists = productAlerts.stream()
                    .anyMatch(a -> a.getWarehouseId().equals(stock.getWarehouseId())
                            && !a.isAcknowledged());

            if (!alertExists) {
                String alertId = "ALERT_" + System.currentTimeMillis();
                InventoryAlert alert = new InventoryAlert(alertId, stock.getProductId(), stock.getWarehouseId(),
                                                         stock.getQuantity(), stock.getMinimumThreshold());
                alerts.add(alert);
                
                // Update indices for optimized lookups
                alertsByProduct.computeIfAbsent(stock.getProductId(), k -> Collections.synchronizedList(new ArrayList<>())).add(alert);
                alertsById.put(alertId, alert);
            }
        }
    }
}
