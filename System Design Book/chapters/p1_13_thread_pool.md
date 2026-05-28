# Thread Pool & Blocking Queue

The capstone of Part I, and the chapter every 4-YOE candidate should
internalize. The two primitives — a **bounded blocking queue** and a
**fixed-size thread pool** built on it — are the building blocks every
other concurrent design relies on. They are also the most common follow-up
questions in any LLD interview after BookMyShow or Inventory.

## Requirements

- A **bounded blocking queue** of generic items with:
  - `put(item)` blocks while full.
  - `take()` blocks while empty.
  - Safe for any number of producers and consumers.
- A **fixed-size thread pool**:
  - `submit(Runnable)` enqueues a task; blocks if the queue is full
    (back-pressure).
  - `shutdown()` lets queued tasks finish, then stops workers.
  - A throwing task **does not kill its worker**.

## The hard part

This is *the* concurrency-from-scratch problem. Three failure modes if you
don't get the details right:

1. **Spurious wakeups.** `wait()` can return for no reason — re-check the
   condition or you'll run with an empty/full queue and corrupt state.
2. **Single-condition deadlock.** If producers and consumers wait on different
   monitors, one camp won't wake the other.
3. **Worker death on uncaught exception.** A `Runnable` that throws ends the
   worker thread if you don't catch it.

## Design (BlockingQueue)

```java
public class BlockingQueue<T> {
    private final Queue<T> queue = new LinkedList<>();
    private final int capacity;

    public synchronized void put(T item) throws InterruptedException {
        while (queue.size() == capacity) {   // 'while', not 'if'
            wait();
        }
        queue.add(item);
        notifyAll();                          // wake possibly-waiting consumer
    }

    public synchronized T take() throws InterruptedException {
        while (queue.isEmpty()) {
            wait();
        }
        T item = queue.poll();
        notifyAll();                          // wake possibly-waiting producer
        return item;
    }
}
```

Four rules make this correct, and you should be able to recite each one:

1. **All state access inside `synchronized`** — same monitor for everyone.
2. **Wait inside a `while` loop, never `if`** — spurious wakeups and stale
   conditions.
3. **`notifyAll`, not `notify`** — both producers and consumers wait on the
   same monitor; `notify` may wake the wrong camp.
4. **Throws `InterruptedException`** — cooperative cancellation is the
   stop signal.

## Design (ThreadPool)

```java
public class ThreadPool {
    private final BlockingQueue<Runnable> tasks;
    private final Worker[] workers;
    private volatile boolean shuttingDown = false;

    public ThreadPool(int numThreads, int queueCapacity) {
        this.tasks = new BlockingQueue<>(queueCapacity);
        this.workers = new Worker[numThreads];
        for (int i = 0; i < numThreads; i++) {
            workers[i] = new Worker("worker-" + i);
            workers[i].start();
        }
    }

    public void submit(Runnable task) throws InterruptedException {
        if (shuttingDown) throw new IllegalStateException("shutting down");
        tasks.put(task);
    }

    public void shutdown() throws InterruptedException {
        while (tasks.size() > 0) Thread.sleep(10);   // drain
        shuttingDown = true;
        for (Worker w : workers) w.interrupt();
        for (Worker w : workers) w.join();
    }

    private class Worker extends Thread {
        Worker(String name) { super(name); }
        public void run() {
            while (!shuttingDown || tasks.size() > 0) {
                try {
                    Runnable t = tasks.take();
                    t.run();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (RuntimeException ex) {
                    // one bad task must not kill its worker
                    System.out.println("task failed: " + ex.getMessage());
                }
            }
        }
    }
}
```

Three details to point at out loud:

- **`submit` blocks if the queue is full** — that's deliberate back-pressure.
  A real pool offers a rejection policy (caller-runs, abort, discard); name
  one when asked.
- **Shutdown drains first**, then interrupts. Interrupt is the stop signal;
  the loop reads it as `InterruptedException` from `take()`.
- **Catch `RuntimeException` per task** — a poison pill must not take down
  the whole pool.

## The `while`-vs-`if` story (interview gold)

This is the canonical follow-up:

> *Why is `wait()` inside a `while`, not an `if`?*

Three reasons (any one is sufficient; together they're airtight):

1. **Spurious wakeups.** The JVM is allowed to wake a thread for no reason.
2. **Multiple-condition monitor.** If both "queue not full" and "queue not
   empty" use the same monitor and the same `notifyAll`, a waiting producer
   may be woken by a producer's add — but the queue's still full, so it
   must re-check.
3. **Interleaving.** Between waking up and re-acquiring the lock, another
   thread may have changed state. Always re-validate.

## Producer-Consumer in five lines

The whole queue makes this trivial:

```java
Runnable producer = () -> { for (int i = 1; i <= N; i++) q.put(i); };
Runnable consumer = () -> { while (true) {
    int x = q.take();
    if (x == POISON) return;
    process(x);
}};
```

A **poison pill** (sentinel value) tells the consumer to stop after producers
are done. Real production uses a separate done-signal (volatile flag,
`CompletableFuture`) — but the pill is the simplest correct shutdown.

## What about `java.util.concurrent`?

Java's `ArrayBlockingQueue`, `LinkedBlockingQueue`, and `ThreadPoolExecutor`
do exactly this — with `ReentrantLock` + `Condition` for finer wakeups
("notify only consumers" or "only producers") and a richer rejection-policy
API. **For the interview, "I'd use `ThreadPoolExecutor`" is the correct
answer when asked what you'd ship**; this chapter is "show me you could
build it yourself."

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Single `synchronized` monitor + `notifyAll` | Simple, correct | Wakes producers and consumers indiscriminately |
| `wait` in `while` | Robust against spurious wakeups | One extra check per loop |
| `submit` blocks on full queue | Natural back-pressure | Caller must handle `InterruptedException` |
| Catch RuntimeException per task | Worker survives bad tasks | Bugs in tasks are silent — log them |

<div class="revision" markdown="1">

**Revision card — Thread Pool & Blocking Queue**

- **One intrinsic lock**, **`wait` inside `while`**, **`notifyAll`**. Recite
  these three.
- **Bounded queue gives back-pressure** — `submit` blocks naturally.
- A throwing task must **not kill its worker** — wrap `run` in try/catch.
- **Shutdown drains then interrupts**; interrupts surface as
  `InterruptedException` from `take`.
- Production-ready answer: `ThreadPoolExecutor` + `ArrayBlockingQueue`. This
  chapter is the from-scratch version that earns trust.

</div>
