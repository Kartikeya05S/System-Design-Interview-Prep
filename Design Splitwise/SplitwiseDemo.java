import java.util.Arrays;

public class SplitwiseDemo {
    public static void main(String[] args) {
        ExpenseManager manager = new ExpenseManager();
        manager.addUser(new User("u1", "Alice"));
        manager.addUser(new User("u2", "Bob"));
        manager.addUser(new User("u3", "Charlie"));

        // 1) Alice pays $300 dinner, split equally among all three.
        System.out.println("Alice pays $300 dinner, split EQUALLY among Alice, Bob, Charlie");
        manager.addExpense("Dinner", 300, "u1",
                Arrays.asList("u1", "u2", "u3"), new EqualSplit(), null);
        manager.showBalances();

        // 2) Bob pays $100 cab, exact split: Bob $20, Charlie $80.
        System.out.println("\nBob pays $100 cab, EXACT split Bob=$20 Charlie=$80");
        manager.addExpense("Cab", 100, "u2",
                Arrays.asList("u2", "u3"), new ExactSplit(), Arrays.asList(20.0, 80.0));
        manager.showBalances();

        // 3) Charlie pays $200 hotel, percent split: Alice 50%, Bob 30%, Charlie 20%.
        System.out.println("\nCharlie pays $200 hotel, PERCENT split Alice=50% Bob=30% Charlie=20%");
        manager.addExpense("Hotel", 200, "u3",
                Arrays.asList("u1", "u2", "u3"), new PercentSplit(), Arrays.asList(50.0, 30.0, 20.0));
        manager.showBalances();

        // 4) Bob settles $50 with Alice.
        System.out.println("\nBob settles up $50 with Alice");
        manager.settleUp("u2", "u1", 50);
        manager.showBalances();

        System.out.println();
        manager.showBalancesFor("u1");
    }
}
