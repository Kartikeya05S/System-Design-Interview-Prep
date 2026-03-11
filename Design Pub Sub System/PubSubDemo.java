public class PubSubDemo {
    public static void main(String[] args) throws InterruptedException {
        // Initialize PubSubService
        PubSubService pubSubService = new PubSubService();

        // Create topics
        pubSubService.createTopic("sports");
        pubSubService.createTopic("technology");
        pubSubService.createTopic("news");

        // Create publishers
        Publisher publisher1 = new Publisher("Publisher-A", pubSubService);
        Publisher publisher2 = new Publisher("Publisher-B", pubSubService);

        // Create subscribers
        Subscriber subscriber1 = new Subscriber("Subscriber-1", pubSubService);
        Subscriber subscriber2 = new Subscriber("Subscriber-2", pubSubService);
        Subscriber subscriber3 = new Subscriber("Subscriber-3", pubSubService);

        pubSubService.displayStatus();

        // Test 1: Single topic with multiple subscribers
        System.out.println("========== TEST 1: Single Topic with Multiple Subscribers ==========\n");
        subscriber1.subscribe("sports");
        subscriber2.subscribe("sports");
        subscriber3.subscribe("sports");

        publisher1.publish("sports", "India won the cricket match!");
        publisher2.publish("sports", "Football season starts next week");
        
        Thread.sleep(500); // Give async delivery time to complete
        pubSubService.displayStatus();

        // Test 2: Multiple topics with different subscribers
        System.out.println("\n========== TEST 2: Multiple Topics with Different Subscribers ==========\n");
        subscriber1.subscribe("technology");
        subscriber2.subscribe("news");

        publisher1.publish("technology", "AI advances to new level");
        publisher2.publish("news", "Breaking: New discovery announced");
        publisher1.publish("sports", "Championship finals tomorrow");

        Thread.sleep(500);
        pubSubService.displayStatus();

        // Test 3: Multiple publishers to same topic
        System.out.println("\n========== TEST 3: Multiple Publishers to Same Topic ==========\n");
        subscriber3.subscribe("news");

        publisher1.publish("news", "Local news update");
        publisher2.publish("news", "International news roundup");

        Thread.sleep(500);

        // Test 4: Subscriber unsubscribe
        System.out.println("\n========== TEST 4: Subscriber Unsubscribe ==========\n");
        subscriber1.unsubscribe("sports");
        publisher1.publish("sports", "Playoff announcement (subscriber1 should not receive)");

        Thread.sleep(500);
        pubSubService.displayStatus();

        // Test 5: FIFO order verification
        System.out.println("\n========== TEST 5: Message Order (FIFO) ==========\n");
        Subscriber subscriber4 = new Subscriber("Subscriber-4", pubSubService);
        subscriber4.subscribe("sports");

        publisher1.publish("sports", "Message 1");
        publisher1.publish("sports", "Message 2");
        publisher1.publish("sports", "Message 3");

        Thread.sleep(500);

        // Test 6: Non-blocking behavior
        System.out.println("\n========== TEST 6: Non-blocking Delivery ==========\n");
        long startTime = System.currentTimeMillis();
        for (int i = 1; i <= 5; i++) {
            publisher1.publish("technology", "Async message " + i);
        }
        long endTime = System.currentTimeMillis();
        System.out.println("[INFO] All messages published in " + (endTime - startTime) + "ms (non-blocking)");

        Thread.sleep(500);

        System.out.println("\n========== DEMO COMPLETE ==========\n");
        pubSubService.displayStatus();

        // Cleanup
        pubSubService.shutdown();
    }
}
