public class ElevatorSystemDemo {
    public static void main(String[] args) throws InterruptedException {
        // Create building with 10 floors and 3 elevators
        Building building = new Building(10, 3);

        // Test 1: Multiple concurrent requests
        System.out.println("========== TEST 1: Internal Requests (From Cabin) ==========\n");
        building.requestElevator(0, 5, RequestType.INTERNAL);
        building.requestElevator(2, 8, RequestType.INTERNAL);
        building.requestElevator(3, 1, RequestType.INTERNAL);
        
        Thread.sleep(2000);
        building.displayStatus();

        // Test 2: External requests (from hall buttons)
        System.out.println("\n========== TEST 2: External Requests (From Hall) ==========\n");
        building.requestElevator(4, 9, RequestType.EXTERNAL);
        building.requestElevator(1, 7, RequestType.EXTERNAL);
        
        Thread.sleep(2000);
        building.displayStatus();

        // Test 3: More concurrent requests
        System.out.println("\n========== TEST 3: Mixed Concurrent Requests ==========\n");
        building.requestElevator(0, 3, RequestType.INTERNAL);
        building.requestElevator(5, 2, RequestType.EXTERNAL);
        building.requestElevator(7, 0, RequestType.INTERNAL);
        building.requestElevator(6, 9, RequestType.EXTERNAL);
        
        Thread.sleep(3000);
        building.displayStatus();

        // Test 4: High load scenario
        System.out.println("\n========== TEST 4: High Load Scenario ==========\n");
        for (int i = 0; i < 5; i++) {
            building.requestElevator(i, (i + 5) % 10, RequestType.INTERNAL);
        }
        
        Thread.sleep(3000);
        building.displayStatus();

        // Test 5: Watch elevator movement
        System.out.println("\n========== TEST 5: Observe Real-time Movement ==========\n");
        building.requestElevator(2, 9, RequestType.INTERNAL);
        building.requestElevator(1, 8, RequestType.EXTERNAL);
        
        for (int i = 0; i < 5; i++) {
            Thread.sleep(2000);
            building.displayStatus();
        }

        // Cleanup
        System.out.println("\n========== DEMO COMPLETE ==========\n");
        building.shutdown();
        Thread.sleep(1000); // Give time for elevator threads to finish
    }
}
