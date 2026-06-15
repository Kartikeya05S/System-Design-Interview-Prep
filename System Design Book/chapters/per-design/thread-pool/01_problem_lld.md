<div class="title-page">
<div class="title">Thread Pool &amp; Blocking Queue</div>
<div class="subtitle">A Complete System Design — LLD + Scaling to a Distributed Task System</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

The capstone of LLD interviews for any 4 YOE candidate. The two
primitives — a **bounded blocking queue** and a **fixed-size
thread pool** built on it — are the building blocks every other
concurrent design relies on.

# Part I — The Problem

## Chapter 1 — What we're building

```text
A bounded blocking queue:
  put(item) blocks while full
  take()    blocks while empty
  safe for any number of producers and consumers.

A fixed-size thread pool:
  submit(Runnable) enqueues; blocks if queue full (back-pressure)
  shutdown() drains queued tasks, then stops workers
  a throwing task does NOT kill its worker.
```

The hard parts:
1. **Spurious wakeups** — `wait()` can return for no reason.
2. **Single-condition deadlock** — producers and consumers waiting
   on different monitors.
3. **Worker death on uncaught exception**.

## Chapter 2 — Requirements

### Functional
- `BlockingQueue<T>` with `put`, `take`, `size`.
- `ThreadPool` with `submit`, `shutdown`.

### Non-functional
- **Correct under any concurrency.**
- **Survives bad tasks.**
- **Graceful shutdown.**

### Out of scope
- Future-style results (mention).
- Dynamic sizing.

## Chapter 3 — One sentence

> *"A bounded blocking queue using wait/notify with the
> while-loop guard + notifyAll; a fixed-size thread pool of
> workers that take() from the queue, run tasks in try/catch,
> and drain on shutdown."*

# Part II — Low-Level Design

## Chapter 4 — The class diagram

```text
                ┌──────────────────────────┐
                │ BlockingQueue<T>         │
                │  capacity                 │
                │  Queue<T> internal        │
                │  ────                     │
                │  put(T) — blocks on full  │
                │  take() — blocks on empty │
                │  size()                   │
                └──────────────────────────┘

                ┌──────────────────────────┐
                │ ThreadPool               │
                │  tasks: BlockingQueue<R> │
                │  workers: Worker[]        │
                │  shuttingDown             │
                │  ────                     │
                │  submit(Runnable)         │
                │  shutdown()               │
                └──────────────────────────┘

                ┌──────────────────────────┐
                │ Worker (inner Thread)    │
                │  loops: take() → run()    │
                │  on RuntimeException:     │
                │    log + continue         │
                └──────────────────────────┘
```

## Chapter 5 — The BlockingQueue (wait/notify done right)

```java
public class BlockingQueue<T> {
    private final Queue<T> queue = new LinkedList<>();
    private final int capacity;

    public BlockingQueue(int capacity) { this.capacity = capacity; }

    public synchronized void put(T item) throws InterruptedException {
        while (queue.size() == capacity) {   // 'while', not 'if'
            wait();
        }
        queue.add(item);
        notifyAll();                          // wake consumers
    }

    public synchronized T take() throws InterruptedException {
        while (queue.isEmpty()) {             // 'while', not 'if'
            wait();
        }
        T item = queue.poll();
        notifyAll();                          // wake producers
        return item;
    }

    public synchronized int size() { return queue.size(); }
}
```

**Four rules that make this correct:**

1. **All state access inside `synchronized`** (one monitor).
2. **`wait()` inside a `while` loop, NEVER `if`** — spurious
   wakeups + stale conditions.
3. **`notifyAll()` not `notify()`** — both producers and consumers
   wait on the same monitor; `notify` could wake the wrong camp.
4. **Throws `InterruptedException`** — cooperative cancellation.

### 5.1 The `while`-not-`if` story (interview gold)

> *"Why `wait()` inside `while`?"*

Three reasons:
1. **Spurious wakeups** — JVM can wake a thread for no reason.
2. **Multiple-condition monitor** — both "not full" and "not
   empty" share one monitor; a producer's add wakes everyone;
   waiting producers must re-check.
3. **Interleaving** — between wake-up and re-acquiring the lock,
   another thread may have changed state. Always re-validate.

## Chapter 6 — The ThreadPool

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
        tasks.put(task);   // blocks if queue full (back-pressure)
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
                    // a bad task must not kill its worker
                    System.out.println("task failed: " + ex.getMessage());
                }
            }
        }
    }
}
```

**Three details:**
1. **`submit` blocks if queue full** — natural back-pressure.
2. **`shutdown` drains then interrupts** — interrupt is the stop
   signal.
3. **`catch (RuntimeException)` per task** — poison pill doesn't
   kill the worker.

## Chapter 7 — Producer-Consumer demo

```java
BlockingQueue<Integer> q = new BlockingQueue<>(5);

Runnable producer = () -> {
    for (int i = 1; i <= N; i++) q.put(i);
    q.put(POISON_PILL);   // sentinel for shutdown
};

Runnable consumer = () -> {
    while (true) {
        int x = q.take();
        if (x == POISON_PILL) return;
        process(x);
    }
};

new Thread(producer).start();
new Thread(consumer).start();
```

**Poison pill** is the simplest correct shutdown signal — when
consumer sees it, exit cleanly.

## Chapter 8 — Tests

| Scenario | Assertion |
|---|---|
| 1 producer + 1 consumer, 1000 items | All processed exactly once |
| 1 producer + N consumers | Equal-ish distribution |
| Queue size = 1 | Strict FIFO; producer blocks immediately when consumer slow |
| Submit while shutting down | Throws |
| Bad task | Worker survives, processes next task |
| Shutdown while items in flight | All drain before workers stop |

## Chapter 9 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Single `synchronized` monitor + `notifyAll` | Simple, correct | Wakes producers AND consumers indiscriminately |
| `wait` in `while` | Robust against spurious wakeups | One extra check per loop |
| `submit` blocks on full queue | Natural back-pressure | Caller must handle `InterruptedException` |
| Catch RuntimeException per task | Worker survives bad tasks | Bugs silent — log them |

# Part III — Scaling to a Distributed Task System

## Chapter 10 — From in-process pool to Celery / SQS

The LLD is one process. The distributed version is **Celery,
AWS SQS, RabbitMQ + workers** — tasks queued in a message broker,
consumed by worker fleets across machines.

### 10.1 Architecture

```text
   producer ─▶ ┌──────────────┐
               │ Task API     │
               └──────┬───────┘
                      │
                      ▼
              ┌────────────────┐
              │ Broker         │  Kafka / Rabbit / SQS / Redis
              │ (durable queue)│
              └──────┬─────────┘
                      │
        ┌─────────────┼─────────────┐
        ▼             ▼             ▼
   ┌────────┐    ┌────────┐    ┌────────┐
   │ Worker │    │ Worker │    │ Worker │
   │ pod 1  │    │ pod 2  │    │ pod N  │
   └────────┘    └────────┘    └────────┘
        │             │             │
        ▼             ▼             ▼
       run task   run task     run task
```

### 10.2 Same patterns at scale

- **The LLD's BlockingQueue** is now a **distributed broker**
  (Kafka/SQS/Rabbit). Pull-based; durable; per-message ack.
- **The LLD's Worker** is now a **process** (or a pod in
  Kubernetes). Reads from broker; runs the task.
- **The LLD's "throw doesn't kill worker"** is now **retry +
  DLQ**: bad messages go to a dead-letter queue after N retries.
- **The LLD's back-pressure** is now **rate-limit at broker** +
  **producer-side circuit breaker**.

### 10.3 The Future / result pattern

```java
CompletableFuture<Result> fut = pool.submit(task);
Result r = fut.get();
```

For distributed: tasks carry a `correlation_id`; results go to a
results-queue (or polled from a key-value store). **Producer
correlates by ID.**

### 10.4 Production extensions

- **Idempotent task IDs** so retries don't double-execute.
- **Priority queues** (urgent vs bulk).
- **Per-tenant quotas** (don't let one customer monopolize).
- **Auto-scaling workers** based on queue depth.

## Chapter 11 — Wrap-up

**What survives**: the producer-consumer pattern. The LLD is the
in-process kernel; the distributed broker is just the kernel
scaled across machines.

## Chapter 12 — Revision card

<div class="revision" markdown="1">

**Revision card — Thread Pool & Blocking Queue**

**LLD — three rules to recite**
- **One intrinsic monitor**, **`wait` inside `while`**, **`notifyAll`**.
- **Bounded queue gives back-pressure** — `submit` blocks naturally.
- A throwing task must **not kill its worker** — wrap `run` in
  try/catch.
- **Shutdown drains then interrupts**; interrupts surface as
  `InterruptedException` from `take`.

**Why `while` not `if` (interview gold)**
1. Spurious wakeups.
2. Multiple conditions share the same monitor.
3. Interleaving between wake and lock-reacquisition.

**Production-ready answer**: `ThreadPoolExecutor` +
`ArrayBlockingQueue`. This chapter is the from-scratch version
that earns trust.

**Scale-up (distributed task system)**
- BlockingQueue → distributed broker (Kafka/SQS/Rabbit).
- Worker → pod; retry + DLQ for bad tasks.
- Future → correlation_id + results queue.
- Idempotency, priority, per-tenant quotas, auto-scaling.

**Hard parts**: spurious wakeups + worker survival.

</div>

## Chapter 13 — Elevator pitch

> *"A bounded blocking queue using wait/notify with the
> while-loop guard and notifyAll; a fixed-size thread pool of
> workers that take() tasks and run them in try/catch so a
> bad task doesn't kill its worker; shutdown drains then
> interrupts. At distributed scale, the queue becomes a broker
> (Kafka/SQS); workers are pods; futures become correlation IDs
> with a results queue; retry + DLQ replace per-task
> try/catch."*
