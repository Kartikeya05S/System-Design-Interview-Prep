import java.util.LinkedList;
import java.util.Queue;

/**
 * A bounded blocking queue built from scratch with the wait/notify monitor pattern
 * — the classic concurrency interview exercise.
 *
 * Rules that make it correct:
 *  - All state access is inside `synchronized` (one lock, the intrinsic monitor).
 *  - Waits are in a `while` loop, never an `if` (guard against spurious wakeups
 *    and the case where another thread changed the state before we re-acquire).
 *  - We `notifyAll` so both producers (waiting on "full") and consumers (waiting
 *    on "empty") get re-checked.
 */
public class BlockingQueue<T> {
    private final Queue<T> queue = new LinkedList<>();
    private final int capacity;

    public BlockingQueue(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("Capacity must be positive");
        }
        this.capacity = capacity;
    }

    /** Add an item, blocking while the queue is full. */
    public synchronized void put(T item) throws InterruptedException {
        while (queue.size() == capacity) {
            wait(); // release the lock and sleep until notified
        }
        queue.add(item);
        notifyAll(); // a consumer may be waiting for an item
    }

    /** Remove and return an item, blocking while the queue is empty. */
    public synchronized T take() throws InterruptedException {
        while (queue.isEmpty()) {
            wait();
        }
        T item = queue.poll();
        notifyAll(); // a producer may be waiting for space
        return item;
    }

    public synchronized int size() {
        return queue.size();
    }
}
