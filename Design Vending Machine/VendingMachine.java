import java.util.Map;

public class VendingMachine {
    private final Inventory inventory;
    private final PaymentStrategy paymentStrategy;
    private VendingState state;
    private boolean transactionLocked;
    private String selectedCode;

    public VendingMachine(Inventory inventory, CashInventory cashInventory) {
        this.inventory = inventory;
        Transaction transaction = new Transaction();
        this.paymentStrategy = new CoinPaymentStrategy(cashInventory, transaction);
        this.state = VendingState.IDLE;
        this.transactionLocked = false;
        this.selectedCode = null;
    }

    public VendingMachine(Inventory inventory, PaymentStrategy paymentStrategy) {
        this.inventory = inventory;
        this.paymentStrategy = paymentStrategy;
        this.state = VendingState.IDLE;
        this.transactionLocked = false;
        this.selectedCode = null;
    }

    public synchronized void addNewItem(Item item, int quantity) {
        inventory.addNewItem(item, quantity);
        displayMessage("Added item " + item.getName() + " with code " + item.getCode());
    }

    public synchronized void restockItem(String code, int quantity) {
        inventory.restock(code, quantity);
        displayMessage("Restocked item code " + code + " by " + quantity);
    }

    public synchronized void loadCash(Coin coin, int count) {
        if (paymentStrategy instanceof CoinPaymentStrategy) {
            if (count <= 0) {
                return;
            }
            CoinPaymentStrategy strategy = (CoinPaymentStrategy) paymentStrategy;
            strategy.loadFloat(coin, count);
            displayMessage("Loaded " + count + " coin(s) of $" + coin.getValue());
        } else {
            displayMessage("Cash loading not supported for current payment strategy.");
        }
    }

    public synchronized void displayItems() {
        displayMessage("Available items:");
        for (Map.Entry<String, Slot> entry : inventory.getSlots().entrySet()) {
            Slot slot = entry.getValue();
            Item item = slot.getItem();
            displayMessage(item.getCode() + " | " + item.getName() + " | $" + item.getPrice()
                    + " | Qty: " + slot.getQuantity());
        }
    }

    public synchronized void insertCoin(Coin coin) {
        if (!transactionLocked) {
            startTransaction();
        }
        if (state == VendingState.DISPENSING || state == VendingState.REFUNDING) {
            displayMessage("Please wait, transaction in progress.");
            return;
        }
        paymentStrategy.acceptCoin(coin);
        state = VendingState.HAS_MONEY;
        displayMessage("Inserted $" + coin.getValue()
                + ". Total: $" + paymentStrategy.getInsertedAmount());
    }

    public synchronized void selectItem(String code) {
        if (!transactionLocked) {
            displayMessage("Insert coins first.");
            return;
        }
        Slot slot = inventory.getSlot(code);
        if (slot == null) {
            displayMessage("Invalid item code: " + code);
            return;
        }
        selectedCode = code;
        state = VendingState.ITEM_SELECTED;
        displayMessage("Selected item: " + slot.getItem().getName()
                + " ($" + slot.getItem().getPrice() + ")");
        attemptPurchase();
    }

    public synchronized void cancelTransaction() {
        if (!transactionLocked) {
            displayMessage("No active transaction to cancel.");
            return;
        }
        state = VendingState.REFUNDING;
        displayMessage("Transaction cancelled. Refunding: $" + paymentStrategy.getInsertedAmount());
        paymentStrategy.refund();
        endTransaction();
    }

    private void startTransaction() {
        paymentStrategy.begin();
        transactionLocked = true;
        state = VendingState.IDLE;
        selectedCode = null;
        displayMessage("Transaction started.");
    }

    private void attemptPurchase() {
        Slot slot = inventory.getSlot(selectedCode);
        if (slot == null) {
            displayMessage("Invalid selection.");
            return;
        }
        if (slot.isEmpty()) {
            displayMessage("Item out of stock. Select another item.");
            return;
        }
        int price = slot.getItem().getPrice();
        PaymentCheck check = paymentStrategy.check(price);
        if (check.getStatus() == PaymentCheckStatus.INSUFFICIENT_FUNDS) {
            displayMessage("Insert $" + (price - check.getInsertedAmount()) + " more.");
            return;
        }
        if (check.getStatus() == PaymentCheckStatus.NO_CHANGE) {
            displayMessage("Unable to make change. Refunding: $" + check.getInsertedAmount());
            paymentStrategy.refund();
            endTransaction();
            return;
        }

        int change = check.getChangeAmount();
        state = VendingState.DISPENSING;
        displayMessage("Processing purchase...");

        boolean itemDispensed = false;
        try {
            slot.dispenseOne();
            itemDispensed = true;
            paymentStrategy.commit(check);
        } catch (RuntimeException ex) {
            if (itemDispensed) {
                slot.restock(1);
            }
            paymentStrategy.refund();
            displayMessage("Transaction failed. Refunding: $" + check.getInsertedAmount());
            endTransaction();
            return;
        }

        displayMessage("Dispensed: " + slot.getItem().getName());
        if (change > 0) {
            displayMessage("Change returned: $" + change);
        }
        endTransaction();
    }

    private void endTransaction() {
        paymentStrategy.begin();
        transactionLocked = false;
        state = VendingState.IDLE;
        selectedCode = null;
        displayMessage("Ready for next customer.");
    }

    private void displayMessage(String message) {
        System.out.println("[VENDING MACHINE] " + message);
    }
}
