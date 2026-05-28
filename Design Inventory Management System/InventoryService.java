import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Main service for inventory management.
 *
 * Thread-safe: all stock mutations are synchronized so two threads can't
 * corrupt a quantity (the "hard part" of this problem). Reads use simple
 * scans over in-memory maps/lists — clear and good enough for this scale.
 */
public class InventoryService {
    private final Map<String, Product> products = new ConcurrentHashMap<>();
    private final Map<String, Warehouse> warehouses = new ConcurrentHashMap<>();
    private final Map<String, StockLevel> stockLevels = new ConcurrentHashMap<>(); // key: productId_warehouseId
    private final List<InventoryTransaction> transactions = Collections.synchronizedList(new ArrayList<>());
    private final List<InventoryAlert> alerts = Collections.synchronizedList(new ArrayList<>());
    private int transactionCounter = 0;

    // ============== Products & Warehouses ==============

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

    // ============== Stock mutations (thread-safe) ==============

    /** Add stock to a warehouse. */
    public synchronized void addStock(String productId, String warehouseId, int quantity, String reason) {
        validate(productId, warehouseId);
        requirePositive(quantity, "addStock");

        StockLevel stock = getOrCreateStockLevel(productId, warehouseId);
        stock.setQuantity(stock.getQuantity() + quantity);

        recordTransaction(productId, warehouseId, TransactionType.ADD, quantity, reason);
        checkAndCreateAlert(stock);
    }

    /** Remove stock from a warehouse. Fails if there isn't enough. */
    public synchronized void removeStock(String productId, String warehouseId, int quantity, String reason) {
        validate(productId, warehouseId);
        requirePositive(quantity, "removeStock");

        StockLevel stock = getOrCreateStockLevel(productId, warehouseId);
        if (stock.getQuantity() < quantity) {
            throw new InsufficientStockException(productId, warehouseId, stock.getQuantity(), quantity);
        }

        stock.setQuantity(stock.getQuantity() - quantity);
        recordTransaction(productId, warehouseId, TransactionType.REMOVE, quantity, reason);
        checkAndCreateAlert(stock);
    }

    /** Set stock to an exact quantity (e.g. after a physical count). */
    public synchronized void updateStock(String productId, String warehouseId, int newQuantity, String reason) {
        validate(productId, warehouseId);
        if (newQuantity < 0) {
            throw new InvalidInventoryOperationException("updateStock", "Quantity cannot be negative");
        }

        StockLevel stock = getOrCreateStockLevel(productId, warehouseId);
        int delta = newQuantity - stock.getQuantity();
        stock.setQuantity(newQuantity);

        recordTransaction(productId, warehouseId, TransactionType.UPDATE, delta, reason);
        checkAndCreateAlert(stock);
    }

    /** Move stock from one warehouse to another (remove + add). */
    public synchronized void transferStock(String productId, String fromWarehouse, String toWarehouse,
                                           int quantity, String reason) {
        requirePositive(quantity, "transferStock");
        removeStock(productId, fromWarehouse, quantity, "Transfer OUT: " + reason);
        addStock(productId, toWarehouse, quantity, "Transfer IN: " + reason);
    }

    public synchronized void setMinimumThreshold(String productId, String warehouseId, int threshold) {
        StockLevel stock = getOrCreateStockLevel(productId, warehouseId);
        stock.setMinimumThreshold(threshold);
        checkAndCreateAlert(stock);
    }

    // ============== Stock queries ==============

    public StockLevel getStockLevel(String productId, String warehouseId) {
        return stockLevels.get(stockKey(productId, warehouseId));
    }

    public List<StockLevel> getStockByProduct(String productId) {
        List<StockLevel> result = new ArrayList<>();
        for (StockLevel stock : stockLevels.values()) {
            if (stock.getProductId().equals(productId)) {
                result.add(stock);
            }
        }
        return result;
    }

    public List<StockLevel> getStockByWarehouse(String warehouseId) {
        List<StockLevel> result = new ArrayList<>();
        for (StockLevel stock : stockLevels.values()) {
            if (stock.getWarehouseId().equals(warehouseId)) {
                result.add(stock);
            }
        }
        return result;
    }

    // ============== Transaction history ==============

    public List<InventoryTransaction> getTransactionHistory(String productId) {
        List<InventoryTransaction> result = new ArrayList<>();
        synchronized (transactions) {
            for (InventoryTransaction tx : transactions) {
                if (tx.getProductId().equals(productId)) {
                    result.add(tx);
                }
            }
        }
        return result;
    }

    public List<InventoryTransaction> getWarehouseTransactionHistory(String warehouseId) {
        List<InventoryTransaction> result = new ArrayList<>();
        synchronized (transactions) {
            for (InventoryTransaction tx : transactions) {
                if (tx.getWarehouseId().equals(warehouseId)) {
                    result.add(tx);
                }
            }
        }
        return result;
    }

    public List<InventoryTransaction> getAllTransactions() {
        return new ArrayList<>(transactions);
    }

    // ============== Alerts ==============

    public List<InventoryAlert> getActiveAlerts() {
        List<InventoryAlert> result = new ArrayList<>();
        synchronized (alerts) {
            for (InventoryAlert alert : alerts) {
                if (!alert.isAcknowledged()) {
                    result.add(alert);
                }
            }
        }
        return result;
    }

    public void acknowledgeAlert(String alertId) {
        synchronized (alerts) {
            for (InventoryAlert alert : alerts) {
                if (alert.getAlertId().equals(alertId)) {
                    alert.acknowledge();
                    return;
                }
            }
        }
    }

    // ============== Helpers ==============

    private String stockKey(String productId, String warehouseId) {
        return productId + "_" + warehouseId;
    }

    private StockLevel getOrCreateStockLevel(String productId, String warehouseId) {
        return stockLevels.computeIfAbsent(stockKey(productId, warehouseId),
                k -> new StockLevel(productId, warehouseId, 0, 10));
    }

    private void requirePositive(int quantity, String op) {
        if (quantity <= 0) {
            throw new InvalidInventoryOperationException(op, "Quantity must be positive");
        }
    }

    private void validate(String productId, String warehouseId) {
        if (productId == null || productId.isEmpty()) {
            throw new InvalidInventoryOperationException("validate", "Product ID cannot be null or empty");
        }
        if (warehouseId == null || warehouseId.isEmpty()) {
            throw new InvalidInventoryOperationException("validate", "Warehouse ID cannot be null or empty");
        }
        if (!products.containsKey(productId)) {
            throw new InvalidInventoryOperationException("validate", "Product not found: " + productId);
        }
        if (!warehouses.containsKey(warehouseId)) {
            throw new InvalidInventoryOperationException("validate", "Warehouse not found: " + warehouseId);
        }
    }

    private void recordTransaction(String productId, String warehouseId, TransactionType type,
                                   int quantity, String description) {
        String id = "TXN_" + System.currentTimeMillis() + "_" + (++transactionCounter);
        transactions.add(new InventoryTransaction(id, productId, warehouseId, type, quantity, description));
    }

    /** Raise a low-stock alert if needed and one isn't already open for this stock. */
    private void checkAndCreateAlert(StockLevel stock) {
        if (!stock.isLowStock()) {
            return;
        }
        synchronized (alerts) {
            for (InventoryAlert alert : alerts) {
                boolean sameStock = alert.getProductId().equals(stock.getProductId())
                        && alert.getWarehouseId().equals(stock.getWarehouseId());
                if (sameStock && !alert.isAcknowledged()) {
                    return; // open alert already exists
                }
            }
            String alertId = "ALERT_" + System.currentTimeMillis() + "_" + alerts.size();
            alerts.add(new InventoryAlert(alertId, stock.getProductId(), stock.getWarehouseId(),
                    stock.getQuantity(), stock.getMinimumThreshold()));
        }
    }
}
