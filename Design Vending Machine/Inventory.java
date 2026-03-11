import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

public class Inventory {
    private final Map<String, Slot> slots = new HashMap<>();

    public void addNewItem(Item item, int quantity) {
        if (item == null || quantity <= 0) {
            throw new IllegalArgumentException("Invalid item or quantity.");
        }
        if (slots.containsKey(item.getCode())) {
            throw new IllegalStateException("Item already exists. Use restock.");
        }
        slots.put(item.getCode(), new Slot(item, quantity));
    }

    public void restock(String code, int quantity) {
        if (quantity <= 0) {
            throw new IllegalArgumentException("Invalid quantity.");
        }
        Slot slot = slots.get(code);
        if (slot == null) {
            throw new IllegalStateException("Item code not found.");
        }
        slot.restock(quantity);
    }

    public Slot getSlot(String code) {
        return slots.get(code);
    }

    public Map<String, Slot> getSlots() {
        return Collections.unmodifiableMap(slots);
    }
}
