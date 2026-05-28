public class RideSharingDemo {
    public static void main(String[] args) {
        RideService service = new RideService(
                new NearestDriverMatchingStrategy(),
                new StandardPricingStrategy(2.50, 1.20)); // $2.50 base + $1.20/unit

        service.registerDriver(new Driver("d1", "Dave", new Location(0, 0)));
        service.registerDriver(new Driver("d2", "Erin", new Location(5, 5)));
        service.registerDriver(new Driver("d3", "Frank", new Location(10, 1)));

        Rider alice = new Rider("r1", "Alice");
        Rider bob = new Rider("r2", "Bob");
        Rider carol = new Rider("r3", "Carol");

        // Alice at (1,1) -> nearest is Dave (0,0)
        System.out.println("Alice requests a ride from (1,1) to (4,5)");
        Trip t1 = service.requestRide(alice, new Location(1, 1), new Location(4, 5));
        service.startTrip(t1);
        service.endTrip(t1);

        // Bob at (6,5) -> Dave is back at (4,5) now (drop-off), Erin at (5,5); nearest is Erin
        System.out.println("\nBob requests a ride from (6,5) to (9,9)");
        Trip t2 = service.requestRide(bob, new Location(6, 5), new Location(9, 9));
        service.startTrip(t2);

        // Carol requests while Erin is busy -> matched to a different free driver
        System.out.println("\nCarol requests a ride from (9,1) to (0,0) (while Erin is on a trip)");
        Trip t3 = service.requestRide(carol, new Location(9, 1), new Location(0, 0));
        service.startTrip(t3);
        service.endTrip(t3);

        service.endTrip(t2);
    }
}
