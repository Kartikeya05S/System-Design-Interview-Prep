# Part II — Low-Level Design

The LLD is one process managing inventory. The repo's `Design
Inventory Management System/` folder is the model. Three patterns
earn their keep: clean entity modeling, thread-safe mutations,
and append-only audit logs.

## Chapter 5 — The six-step playbook

1. **Scope.** One process. Products, warehouses, stock levels;
   atomic mutations; transaction history; alerts.
2. **Nouns.** `Product`, `Warehouse`, `StockLevel`,
   `InventoryTransaction`, `InventoryAlert`, `TransactionType`,
   `InventoryService`.
3. **Behaviors.** `addStock`, `removeStock`, `updateStock`,
   `transferStock`, `setMinimumThreshold`, `getStockLevel`,
   query methods.
4. **Pattern.** **Synchronized** mutations + **append-only audit**;
   simple model.
5. **API.** Above + queries by product/warehouse.
6. **Hard part.** **Thread safety on stock mutations** without
   killing throughput.

## Chapter 6 — The class diagram

```text
                ┌────────────────────────────┐
                │ InventoryService            │
                │  products:    Map           │
                │  warehouses:  Map           │
                │  stockLevels: Map           │ → key: SKU_warehouseId
                │  transactions: List         │ → audit log
                │  alerts:      List          │
                │  ──────────                 │
                │  addProduct, addWarehouse   │
                │  addStock, removeStock      │
                │  updateStock, transferStock │
                │  query methods              │
                └─────────────┬──────────────┘
                              │
        ┌─────────────────────┼──────────────────────┐
        ▼                     ▼                      ▼
   ┌────────┐         ┌─────────────┐         ┌──────────────┐
   │Product │         │ Warehouse   │         │ StockLevel    │
   │ id, name│         │ id, name    │         │ productId     │
   │ desc, $ │         │ location    │         │ warehouseId   │
   └────────┘         │ capacity    │         │ quantity      │
                      └─────────────┘         │ minThreshold  │
                                              └──────────────┘

                ┌──────────────────────────────┐
                │ InventoryTransaction          │ ← audit (append-only)
                │ id, productId, warehouseId    │
                │ type: ADD/REMOVE/UPDATE       │
                │ quantity, timestamp           │
                │ description                   │
                └──────────────────────────────┘

                ┌──────────────────────────────┐
                │ InventoryAlert                │ ← low-stock alert
                │ id, productId, warehouseId    │
                │ currentStock, threshold       │
                │ acknowledged                  │
                └──────────────────────────────┘
```

**Reading the diagram.** Three entities (Product, Warehouse,
StockLevel) plus an append-only audit log (Transaction) and an
alert table. The `InventoryService` orchestrates everything with
synchronized mutations.

The signature pattern is **thread-safe mutations with audit
trail**. The signature hard part is **atomic decrement** under
contention.

## Chapter 7 — Code walkthrough

### 7.1 The `StockLevel`

```java
public class StockLevel {
    private final String productId;
    private final String warehouseId;
    private volatile int quantity;
    private volatile int minimumThreshold;
    private volatile long lastUpdated;

    public boolean isLowStock() {
        return quantity < minimumThreshold;
    }

    public int getStockAboveMinimum() {
        return Math.max(0, quantity - minimumThreshold);
    }
}
```

**`volatile` fields** for cross-thread visibility. The full
mutation happens under synchronization in the service; volatile
ensures readers see the latest values.

### 7.2 The `removeStock` (the hot path)

```java
public synchronized void removeStock(String productId, String warehouseId,
                                      int quantity, String reason) {
    validate(productId, warehouseId);
    requirePositive(quantity, "removeStock");

    StockLevel stock = getOrCreateStockLevel(productId, warehouseId);
    if (stock.getQuantity() < quantity) {
        throw new InsufficientStockException(
            productId, warehouseId, stock.getQuantity(), quantity);
    }

    stock.setQuantity(stock.getQuantity() - quantity);
    recordTransaction(productId, warehouseId, TransactionType.REMOVE,
                       quantity, reason);
    checkAndCreateAlert(stock);
}
```

**Three things to call out:**

1. **The whole method is `synchronized`.** Without it, two threads
   could both see `quantity = 10`, both pass the `>= 5` check, both
   decrement → result is -5, not 0. Service-wide sync is the LLD's
   solution.
2. **Check-then-decrement is atomic** because it's inside the
   `synchronized` block.
3. **Audit record is appended** in the same critical section, so
   the history is consistent with the actual stock state.

The `InsufficientStockException` is thrown synchronously — the
caller sees the failure immediately and can react.

### 7.3 The `transferStock`

```java
public synchronized void transferStock(String productId,
                                        String fromWarehouse,
                                        String toWarehouse,
                                        int quantity, String reason) {
    requirePositive(quantity, "transferStock");
    removeStock(productId, fromWarehouse, quantity, "Transfer OUT: " + reason);
    addStock(productId, toWarehouse, quantity, "Transfer IN: " + reason);
}
```

A transfer is **two stock operations**, both inside the same
synchronized block. Either both succeed or neither does (the
`removeStock` throws on insufficient, which propagates before
`addStock` runs).

In HLD this becomes a saga — but the LLD's synchronized model
maps cleanly.

### 7.4 The audit log

```java
private void recordTransaction(String productId, String warehouseId,
                                TransactionType type, int quantity,
                                String description) {
    String txnId = "TXN_" + System.currentTimeMillis() + "_" + (++txnCounter);
    InventoryTransaction t = new InventoryTransaction(
        txnId, productId, warehouseId, type, quantity, description);
    transactions.add(t);
}
```

**Append-only.** Never updated, never deleted. The audit is the
source of truth for replay — if the in-memory state is ever
suspect, we can recompute from the transaction log.

### 7.5 The alert generation

```java
private void checkAndCreateAlert(StockLevel stock) {
    if (!stock.isLowStock()) return;
    boolean already = alerts.stream().anyMatch(a ->
        a.getProductId().equals(stock.getProductId())
        && a.getWarehouseId().equals(stock.getWarehouseId())
        && !a.isAcknowledged());
    if (already) return;
    String alertId = "ALERT_" + System.currentTimeMillis() + "_" + alerts.size();
    InventoryAlert alert = new InventoryAlert(
        alertId, stock.getProductId(), stock.getWarehouseId(),
        stock.getQuantity(), stock.getMinimumThreshold());
    alerts.add(alert);
}
```

**Deduplicates open alerts.** Only one unacknowledged alert per
(product, warehouse) at a time. Prevents alert spam when stock
hovers near the threshold.

## Chapter 8 — Concurrency

| Race | LLD fix | HLD equivalent |
|---|---|---|
| Two threads both decrement | `synchronized removeStock` | Versioned CAS in DB |
| Read while mutation in flight | `volatile` fields | Read replicas (eventual) |
| Transfer crash mid-flight | Synchronized covers both halves | Saga with compensation |
| Concurrent alerts created | Dedup check inside synchronized | Same logic, distributed |

The crucial invariant: **on_hand never goes negative**. Enforced
by the **check-then-decrement** inside the synchronized block.

## Chapter 9 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Service-wide `synchronized` | Simple, correct | Single bottleneck; HLD distributes |
| `volatile` for state visibility | Cross-thread reads | No atomicity guarantee on its own |
| Append-only audit | Replayable history | Storage grows |
| Alert dedup | No spam | Slight scanning cost |
| Throw on insufficient stock | Caller knows immediately | No async retry built in |

## Chapter 10 — Wrap-up

Five things on the whiteboard:

1. **5 entities.** Product, Warehouse, StockLevel, InventoryTransaction,
   InventoryAlert.
2. **`synchronized removeStock`** for the check-then-decrement
   atomic.
3. **Append-only audit log** for replay.
4. **Volatile fields** for cross-thread visibility.
5. **Hard part:** atomic decrement under contention. Solved by
   service-wide sync in LLD; versioned CAS in HLD.

The LLD survives unchanged to HLD; the synchronized block becomes
a SQL `UPDATE ... WHERE version = X AND quantity >= Y`. The audit
log becomes a Kafka stream. The shape is identical.
