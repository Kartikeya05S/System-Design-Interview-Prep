public class Slot {
    private final Item item;
    private int quantity;

    public Slot(Item item, int quantity) {
        this.item = item;
        this.quantity = quantity;
    }

    public Item getItem() {
        return item;
    }

    public int getQuantity() {
        return quantity;
    }

    public boolean isEmpty() {
        return quantity <= 0;
    }

    public void restock(int units) {
        if (units <= 0) {
            return;
        }
        quantity += units;
    }

    public void dispenseOne() {
        if (quantity <= 0) {
            throw new IllegalStateException("Item out of stock.");
        }
        quantity -= 1;
    }
}
