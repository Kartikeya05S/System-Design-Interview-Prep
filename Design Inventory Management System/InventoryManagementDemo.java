/**
 * Demonstration of the Inventory Management System.
 * Shows basic operations: add products, warehouses, add/remove stock,
 * view inventory, transfer stock, and handle alerts.
 */
public class InventoryManagementDemo {
    public static void main(String[] args) {
        InventoryService inventory = new InventoryService();

        // ============== Setup: Add Products ==============
        System.out.println("=== Adding Products ===");
        Product laptop = new Product("P001", "Laptop", "Dell XPS 13", 999.99);
        Product mouse = new Product("P002", "Mouse", "Wireless Mouse", 29.99);
        Product keyboard = new Product("P003", "Keyboard", "Mechanical Keyboard", 149.99);

        inventory.addProduct(laptop);
        inventory.addProduct(mouse);
        inventory.addProduct(keyboard);

        System.out.println("Products added: " + inventory.getAllProducts().size());

        // ============== Setup: Add Warehouses ==============
        System.out.println("\n=== Adding Warehouses ===");
        Warehouse nyWarehouse = new Warehouse("WH001", "New York Warehouse", "New York", 10000);
        Warehouse laWarehouse = new Warehouse("WH002", "Los Angeles Warehouse", "Los Angeles", 8000);
        Warehouse chicagoWarehouse = new Warehouse("WH003", "Chicago Warehouse", "Chicago", 5000);

        inventory.addWarehouse(nyWarehouse);
        inventory.addWarehouse(laWarehouse);
        inventory.addWarehouse(chicagoWarehouse);

        System.out.println("Warehouses added: " + inventory.getAllWarehouses().size());

        // ============== Set Minimum Thresholds ==============
        System.out.println("\n=== Setting Minimum Stock Thresholds ===");
        inventory.setMinimumThreshold("P001", "WH001", 20);
        inventory.setMinimumThreshold("P002", "WH001", 50);
        inventory.setMinimumThreshold("P001", "WH002", 15);

        // ============== Add Stock ==============
        System.out.println("\n=== Adding Stock ===");
        inventory.addStock("P001", "WH001", 100, "Initial stock - Laptops");
        inventory.addStock("P002", "WH001", 200, "Initial stock - Mice");
        inventory.addStock("P003", "WH001", 150, "Initial stock - Keyboards");

        inventory.addStock("P001", "WH002", 80, "Initial stock - Laptops LA");
        inventory.addStock("P002", "WH002", 300, "Initial stock - Mice LA");

        System.out.println("Stock added successfully");

        // ============== View Stock Levels ==============
        System.out.println("\n=== Current Stock Levels (NY Warehouse) ===");
        for (StockLevel stock : inventory.getStockByWarehouse("WH001")) {
            System.out.println(stock);
        }

        // ============== View Stock by Product ==============
        System.out.println("\n=== Stock Levels for Laptops Across Warehouses ===");
        for (StockLevel stock : inventory.getStockByProduct("P001")) {
            System.out.println(stock);
        }

        // ============== Remove Stock ==============
        System.out.println("\n=== Removing Stock (Sale) ===");
        inventory.removeStock("P001", "WH001", 50, "Sale order #ORD001");
        inventory.removeStock("P002", "WH001", 30, "Sale order #ORD002");

        System.out.println("Stock after removal:");
        for (StockLevel stock : inventory.getStockByWarehouse("WH001")) {
            System.out.println(stock);
        }

        // ============== Trigger Low Stock Alert ==============
        System.out.println("\n=== Removing More Stock to Trigger Alert ===");
        inventory.removeStock("P001", "WH001", 35, "Sale order #ORD003");
        System.out.println("Current stock for P001 in WH001: " +
                inventory.getStockLevel("P001", "WH001").getQuantity());

        // ============== View Active Alerts ==============
        System.out.println("\n=== Active Alerts ===");
        for (InventoryAlert alert : inventory.getActiveAlerts()) {
            System.out.println(alert);
        }

        // ============== Acknowledge Alert ==============
        System.out.println("\n=== Acknowledging Alert ===");
        if (!inventory.getActiveAlerts().isEmpty()) {
            String alertId = inventory.getActiveAlerts().get(0).getAlertId();
            inventory.acknowledgeAlert(alertId);
            System.out.println("Alert acknowledged: " + alertId);
        }

        System.out.println("Active alerts remaining: " + inventory.getActiveAlerts().size());

        // ============== Stock Transfer ==============
        System.out.println("\n=== Transferring Stock Between Warehouses ===");
        inventory.transferStock("P001", "WH001", "WH002", 10, "Rebalancing inventory");

        System.out.println("\nStock in NY Warehouse (P001): " +
                inventory.getStockLevel("P001", "WH001").getQuantity());
        System.out.println("Stock in LA Warehouse (P001): " +
                inventory.getStockLevel("P001", "WH002").getQuantity());

        // ============== Update Stock (Adjustment) ==============
        System.out.println("\n=== Stock Adjustment (Inventory Count) ===");
        inventory.updateStock("P002", "WH001", 165, "Physical count adjustment - variance corrected");

        System.out.println("Updated stock for P002 in WH001: " +
                inventory.getStockLevel("P002", "WH001").getQuantity());

        // ============== Transaction History ==============
        System.out.println("\n=== Transaction History for P001 ===");
        for (InventoryTransaction tx : inventory.getTransactionHistory("P001")) {
            System.out.println(tx);
        }

        // ============== Warehouse Transaction History ==============
        System.out.println("\n=== All Transactions in NY Warehouse ===");
        for (InventoryTransaction tx : inventory.getWarehouseTransactionHistory("WH001")) {
            System.out.println(tx);
        }

        // ============== Final Summary ==============
        System.out.println("\n=== Final Inventory Summary ===");
        System.out.println("Total transactions recorded: " + inventory.getAllTransactions().size());
        System.out.println("Total active alerts: " + inventory.getActiveAlerts().size());

        System.out.println("\nFinal Stock Levels:");
        for (String warehouseId : inventory.getAllWarehouses().keySet()) {
            System.out.println("\n" + inventory.getWarehouse(warehouseId).getName() + ":");
            for (StockLevel stock : inventory.getStockByWarehouse(warehouseId)) {
                System.out.println("  " + stock);
            }
        }
    }
}
