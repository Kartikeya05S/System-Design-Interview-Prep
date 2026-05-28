/**
 * Submit more tasks than there are threads; the pool's 3 workers pull them off
 * the shared queue and run them concurrently. shutdown() drains the queue first,
 * then stops the workers.
 */
public class ThreadPoolDemo {
    public static void main(String[] args) throws InterruptedException {
        ThreadPool pool = new ThreadPool(3, 10);

        for (int i = 1; i <= 8; i++) {
            final int taskId = i;
            pool.submit(() -> {
                System.out.println("[" + Thread.currentThread().getName() + "] running task " + taskId);
                try {
                    Thread.sleep(50);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                System.out.println("[" + Thread.currentThread().getName() + "] finished task " + taskId);
            });
        }

        // A task that throws — the worker should survive it.
        pool.submit(() -> {
            throw new RuntimeException("boom from a bad task");
        });

        pool.shutdown();
        System.out.println("Thread pool demo done.");
    }
}
