/**
 * Producer-consumer over the custom BlockingQueue.
 *
 * Two producers push numbers into a small (capacity 5) queue; two consumers
 * pull them. Producers block when the queue is full, consumers block when it
 * is empty — no busy-waiting, no lost items. A "poison pill" tells each
 * consumer to stop once all real items are produced.
 */
public class ProducerConsumerDemo {
    private static final int POISON_PILL = Integer.MIN_VALUE;

    public static void main(String[] args) throws InterruptedException {
        BlockingQueue<Integer> queue = new BlockingQueue<>(5);
        int itemsPerProducer = 5;

        Runnable producer = () -> {
            for (int i = 1; i <= itemsPerProducer; i++) {
                try {
                    queue.put(i);
                    System.out.println(Thread.currentThread().getName() + " produced " + i);
                    Thread.sleep(20);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        };

        Runnable consumer = () -> {
            try {
                while (true) {
                    int item = queue.take();
                    if (item == POISON_PILL) {
                        return;
                    }
                    System.out.println("        " + Thread.currentThread().getName() + " consumed " + item);
                    Thread.sleep(40);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };

        Thread p1 = new Thread(producer, "producer-1");
        Thread p2 = new Thread(producer, "producer-2");
        Thread c1 = new Thread(consumer, "consumer-1");
        Thread c2 = new Thread(consumer, "consumer-2");

        c1.start();
        c2.start();
        p1.start();
        p2.start();

        p1.join();
        p2.join();

        // All items produced — send one poison pill per consumer to stop them.
        queue.put(POISON_PILL);
        queue.put(POISON_PILL);

        c1.join();
        c2.join();
        System.out.println("Producer-consumer demo done.");
    }
}
