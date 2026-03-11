public class VendingMachineDemo {
    public static void main(String[] args) {
        Inventory inventory = new Inventory();
        CashInventory cashInventory = new CashInventory();
        VendingMachine machine = new VendingMachine(inventory, cashInventory);

        machine.loadCash(Coin.ONE, 10);
        machine.loadCash(Coin.FIVE, 5);
        machine.loadCash(Coin.TEN, 2);

        machine.addNewItem(new Item("A1", "Chips", 6), 5);
        machine.addNewItem(new Item("B2", "Soda", 8), 3);
        machine.addNewItem(new Item("C3", "Candy", 5), 10);

        machine.displayItems();

        machine.insertCoin(Coin.FIVE);
        machine.insertCoin(Coin.ONE);
        machine.selectItem("A1");

        machine.insertCoin(Coin.TEN);
        machine.selectItem("B2");

        machine.insertCoin(Coin.FIVE);
        machine.cancelTransaction();
    }
}
