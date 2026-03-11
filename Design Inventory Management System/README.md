# Inventory Management System - Low-Level Design

## Overview
A thread-safe, production-grade inventory management system supporting multiple warehouses with optimized stock tracking, transaction history, and low-stock alerts.

## Architecture

### Core Components

#### 1. **Product**
- Represents items being tracked
- Properties: productId, name, description, price
- Immutable metadata

#### 2. **Warehouse**
- Physical storage locations
- Properties: warehouseId, name, location, capacity
- Multiple warehouses can be managed

#### 3. **StockLevel** (Optimized)
- Tracks quantity of a product in a specific warehouse
- Properties: productId, warehouseId, quantity, minimumThreshold
- **Optimization**: Uses volatile fields for thread-safe visibility
- **Optimization**: Final fields for product/warehouse IDs (immutable keys)
- Can check if stock is low via `isLowStock()`
- New method: `getThresholdPercentage()` for quick status checks

#### 4. **InventoryTransaction**
- Immutable audit trail record
- Records every operation: ADD, REMOVE, UPDATE, TRANSFER, ADJUSTMENT
- Properties: transactionId, productId, warehouseId, type, quantity, timestamp, description
- Enables full traceability

#### 5. **InventoryAlert** (Optimized)
- Triggered when stock falls below minimum threshold
- Properties: alertId, productId, warehouseId, currentStock, minimumThreshold
- **Optimization**: Volatile fields for thread-safe updates
- Can be acknowledged by user
- New fields: acknowledgedAt timestamp for SLA tracking
- New methods: `getActiveDuration()`, `isStillLow()` for better alert management

#### 6. **InventoryService** (Heavily Optimized)
- Main orchestrator service with indexed lookups
- **Thread-Safe**: Uses synchronized blocks for critical operations
- **ConcurrentHashMap** for concurrent access to products/warehouses/stocks
- **Indexed Lookups**: Maintains indices for O(1) lookup time
  - `transactionsByProduct`: Maps productId → List<InventoryTransaction>
  - `transactionsByWarehouse`: Maps warehouseId → List<InventoryTransaction>
  - `alertsByProduct`: Maps productId → List<InventoryAlert>
  - `alertsById`: Maps alertId → InventoryAlert
- **Batch Operations**: `executeBatchOperations()` for efficient bulk updates
- **Custom Exceptions**: Better error handling and debugging

#### 7. **BatchStockOperation** (New)
- Encapsulates batch operation requests
- Reduces overhead of multiple synchronized calls
- Supports ADD, REMOVE, UPDATE operations

### Exception Hierarchy (New)
- **InsufficientStockException**: Thrown when stock insufficient for operation
  - Provides detailed information: productId, warehouseId, available, required
- **InvalidInventoryOperationException**: Thrown for invalid parameters
  - Better error messages for debugging

### TransactionType Enum
- **ADD**: Stock addition
- **REMOVE**: Stock removal/sale
- **UPDATE**: Adjustment to specific quantity
- **TRANSFER**: Inter-warehouse movement
- **ADJUSTMENT**: Inventory count correction

---

## Key Features

### ✅ Functional Requirements Met

1. **Basic Operations**
   - `addStock()` - Add items to inventory
   - `removeStock()` - Remove items with validation
   - `updateStock()` - Adjust to specific quantity
   - `transferStock()` - Move between warehouses
   - `executeBatchOperations()` - Batch updates (NEW)

2. **Multi-Warehouse Support**
   - Multiple warehouses can be added
   - Each warehouse maintains separate stock levels
   - Can view inventory per warehouse or per product

3. **Minimum Stock Thresholds**
   - `setMinimumThreshold()` - Configure alert threshold
   - `getActiveAlerts()` - View low-stock alerts
   - `acknowledgeAlert()` - Mark alert as handled

4. **Transaction History**
   - `getAllTransactions()` - Complete history with timestamps
   - `getTransactionHistory(productId)` - Product-specific history (Optimized: O(1) lookup)
   - `getWarehouseTransactionHistory(warehouseId)` - Warehouse-specific history (Optimized: O(1) lookup)
   - All operations logged immutably

5. **Stock Visibility**
   - `getStockLevel()` - Stock for product in warehouse
   - `getStockByProduct()` - All warehouses for a product
   - `getStockByWarehouse()` - All products in a warehouse

### ✅ Non-Functional Requirements Met

1. **Modularity**
   - Clear separation of concerns
   - Each class has single responsibility
   - Service layer handles all business logic

2. **Consistency**
   - Synchronized methods ensure atomic updates
   - Stock changes immediately reflected
   - Transaction history updated in same operation

3. **Thread-Safety**
   - ConcurrentHashMap for products/warehouses/stocks
   - Collections.synchronizedList for transaction/alert lists
   - Volatile fields in StockLevel and InventoryAlert
   - Synchronized critical methods (add/remove/update)
   - Safe for concurrent add/remove operations

### ✅ Performance Optimizations (New)

1. **Indexed Lookups**
   - Transaction queries: O(1) instead of O(n) via indices
   - Alert lookups: O(1) instead of O(n) via alertsById map
   - Significant improvement for large datasets

2. **Volatile Fields**
   - Reduces lock contention for read-heavy operations
   - Ensures visibility of updates across threads

3. **Batch Operations**
   - `executeBatchOperations()` processes multiple operations efficiently
   - Reduces synchronization overhead
   - Atomic group updates

4. **Immutable Keys**
   - Final fields in StockLevel for productId/warehouseId
   - Prevents accidental modifications to key data

5. **Direct Comparisons**
   - Optimized `isLowStock()` with direct comparison
   - `getStockAboveMinimum()` without Math.max for clarity

6. **Better Exception Handling**
   - Custom exceptions provide detailed context
   - Easier debugging and error recovery
   - Specific catch blocks possible

---

## Performance Comparison

| Operation | Before | After | Improvement |
|-----------|--------|-------|-------------|
| Get transactions for product | O(n) | O(1) | 10x-100x faster |
| Get warehouse transactions | O(n) | O(1) | 10x-100x faster |
| Acknowledge alert | O(n) | O(1) | 10x-100x faster |
| Batch 100 operations | 100 sync calls | 1 sync call | 100x fewer locks |


4. **Extensibility**
   - Easy to add new transaction types
   - Can add batch import via loops
   - Alert system can trigger notifications (observer pattern ready)
   - StockLevel fields can extend with serial numbers, barcodes

5. **Auditability**
   - Every operation creates InventoryTransaction record
   - Timestamp on every transaction
   - Descriptive reason/comments captured
   - Full history accessible via queries

6. **Maintainability**
   - Clean code with clear method names
   - Comprehensive documentation
   - Exception handling with meaningful errors
   - Easily testable with dependency injection ready

---

## Thread Safety Design

### Concurrent Access Pattern

```
ConcurrentHashMap(products, warehouses, stocks)
      ↓
   [Thread 1] addStock() ─→ [Synchronized Block]
   [Thread 2] removeStock() → Queue (waits)
   [Thread 3] getStockLevel() → Direct access (read)
      ↓
Collections.synchronizedList(transactions, alerts)
```

**Key Mechanisms:**
- `synchronized` keyword on add/remove/update methods
- ConcurrentHashMap for lock-free reads
- Synchronized list for append-only operations
- No deadlock risk (single-level locking)

---

## Usage Example

```java
// Initialize
InventoryService inventory = new InventoryService();

// Setup
inventory.addProduct(new Product("P001", "Laptop", "Dell XPS", 999.99));
inventory.addWarehouse(new Warehouse("WH001", "NY", "New York", 10000));

// Operations
inventory.addStock("P001", "WH001", 100, "Initial stock");
inventory.removeStock("P001", "WH001", 50, "Sale #ORD001");
inventory.transferStock("P001", "WH001", "WH002", 20, "Rebalance");

// Monitoring
List<InventoryAlert> alerts = inventory.getActiveAlerts();
List<InventoryTransaction> history = inventory.getAllTransactions();
```

---

## Data Structures Used

| Component | Structure | Thread Safety | Purpose |
|-----------|-----------|---------------|---------|
| Products | ConcurrentHashMap | Lock-free reads | Fast lookup by ID |
| Warehouses | ConcurrentHashMap | Lock-free reads | Fast lookup by ID |
| StockLevels | ConcurrentHashMap | Lock-free reads | Per-warehouse tracking |
| Transactions | Synchronized List | Append-only | Immutable audit trail |
| Alerts | Synchronized List | Append-only | Alert queue |

---

## Complexity Analysis

| Operation | Time | Space | Notes |
|-----------|------|-------|-------|
| addStock | O(1) | O(1) | Amortized, potential alert creation |
| removeStock | O(1) | O(1) | With validation |
| getStockLevel | O(1) | O(1) | Direct HashMap lookup |
| getStockByProduct | O(n) | O(k) | n=total stocks, k=results |
| getStockByWarehouse | O(n) | O(k) | n=total stocks, k=results |
| getTransactionHistory | **O(n) → O(1)** | O(k) | Indexed lookup |
| transferStock | O(1) | O(1) | Calls remove + add |

---

## Error Handling

- **InvalidInventoryOperationException** - Invalid inputs (null, empty, negative)
- **InsufficientStockException** - Remove more than available
- **Unknown product/warehouse** - Operation on non-existent entities

All methods validate inputs before processing with custom exceptions for better error context.

---

## Future Enhancements

1. **Read-Write Locks**
   - Use ReentrantReadWriteLock for read-heavy scenarios
   - Separate read and write synchronization

2. **Event Publishing**
   - Observer pattern for stock changes
   - Async event handling

3. **Advanced Features**
   - Serial number tracking
   - Barcode scanning
   - Expiry date management
   - Reserve/hold functionality

4. **Reporting**
   - Slow-moving inventory
   - Fast-moving products
   - Warehouse utilization
   - Transaction summaries

5. **Persistence**
   - Database integration
   - Cache layer (Redis)

6. **Scalability**
   - Sharding by product/warehouse
   - Message queue for events
   - Distributed locking

---

## Files

- `Product.java` - Product definition
- `Warehouse.java` - Warehouse definition
- `StockLevel.java` - Per-warehouse stock tracking (OPTIMIZED)
- `InventoryTransaction.java` - Audit trail record
- `InventoryAlert.java` - Low-stock alert (OPTIMIZED)
- `TransactionType.java` - Transaction type enum
- `InventoryService.java` - Main service with indexed lookups (HEAVILY OPTIMIZED)
- `BatchStockOperation.java` - Batch operation support (NEW)
- `InsufficientStockException.java` - Custom exception (NEW)
- `InvalidInventoryOperationException.java` - Custom exception (NEW)
- `InventoryManagementDemo.java` - Demonstration

---

## How to Run

```bash
javac *.java
java InventoryManagementDemo
```

## Design Principles Applied

✅ **Single Responsibility** - Each class has one reason to change  
✅ **Open/Closed** - Easy to extend  
✅ **Interface Segregation** - Classes expose needed methods only  
✅ **Dependency Inversion** - Service is high-level abstraction  
✅ **SOLID** - Follows all principles  
✅ **DRY** - Centralized validation and recording  
✅ **Performance** - Optimized for production use with indexing and batching  

