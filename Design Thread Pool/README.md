# Thread Pool + Blocking Queue (Concurrency)

Build the two primitives every concurrency interview circles back to: a bounded
**blocking queue** with `wait`/`notify`, and a fixed-size **thread pool** on top of it.

## The interview points
- **Monitor pattern done right** in `BlockingQueue`:
  - all shared state touched only inside `synchronized`,
  - `wait()` inside a **`while`** loop (not `if`) — guards spurious wakeups and stale conditions,
  - `notifyAll()` so both blocked producers and consumers get re-checked.
- **Decoupling work submission from execution** in `ThreadPool`: workers block on `take()` until a task arrives — no busy-waiting.
- **Robustness**: a task that throws doesn't kill its worker; `shutdown()` drains the queue, then interrupts workers (interrupt = the stop signal).

## Files
| File | Role |
|---|---|
| `BlockingQueue<T>` | bounded queue, `put`/`take` block on full/empty |
| `ThreadPool` | N worker threads pulling `Runnable`s off a shared queue |
| `ProducerConsumerDemo` | producers/consumers over the raw queue (poison pill to stop) |
| `ThreadPoolDemo` | submit 8 tasks to 3 workers + a throwing task |

## Run
```bash
javac *.java
java ProducerConsumerDemo
java ThreadPoolDemo
```

## Why `while` not `if` (the classic follow-up)
After `wait()` returns, the condition that put you to sleep may no longer hold
(another thread may have consumed the item, or the wakeup was spurious).
Re-checking in a loop is the only safe option.

## Natural extensions (mention, don't over-build)
- `Future`/`Callable` for return values; named rejection policies when the queue is full.
- Dynamic pool sizing; per-task priorities (priority queue).
