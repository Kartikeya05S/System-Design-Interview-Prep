/**
 * A minimal fixed-size thread pool: a set of worker threads that pull tasks
 * off a shared BlockingQueue. This is exactly how a real pool decouples
 * "submitting work" from "running work".
 */
public class ThreadPool {
    private final BlockingQueue<Runnable> taskQueue;
    private final Worker[] workers;
    private volatile boolean shuttingDown = false;

    public ThreadPool(int numThreads, int queueCapacity) {
        this.taskQueue = new BlockingQueue<>(queueCapacity);
        this.workers = new Worker[numThreads];
        for (int i = 0; i < numThreads; i++) {
            workers[i] = new Worker("worker-" + i);
            workers[i].start();
        }
    }

    /** Hand a task to the pool. Blocks if the queue is full (back-pressure). */
    public void submit(Runnable task) throws InterruptedException {
        if (shuttingDown) {
            throw new IllegalStateException("Pool is shutting down");
        }
        taskQueue.put(task);
    }

    /** Stop accepting work and let workers finish, then interrupt them. */
    public void shutdown() throws InterruptedException {
        // Let queued tasks drain before tearing down.
        while (taskQueue.size() > 0) {
            Thread.sleep(10);
        }
        shuttingDown = true;
        for (Worker w : workers) {
            w.interrupt();
        }
        for (Worker w : workers) {
            w.join();
        }
    }

    /** A worker loops forever, taking and running one task at a time. */
    private class Worker extends Thread {
        Worker(String name) {
            super(name);
        }

        @Override
        public void run() {
            while (!shuttingDown || taskQueue.size() > 0) {
                try {
                    Runnable task = taskQueue.take();
                    task.run();
                } catch (InterruptedException e) {
                    // Interrupt is our shutdown signal.
                    Thread.currentThread().interrupt();
                    return;
                } catch (RuntimeException e) {
                    // One bad task must not kill the worker.
                    System.out.println("[" + getName() + "] task failed: " + e.getMessage());
                }
            }
        }
    }
}
