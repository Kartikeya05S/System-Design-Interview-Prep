# Scaling Thread Pool to a Distributed Task System

The LLD's bounded queue and worker pool are a one-process pattern. Scale
them across machines and you get a **distributed task system** — Celery,
Sidekiq, AWS SQS + Lambda, Kafka + workers — the backbone of every async
operation in every system in Part II. This is the chapter where the LLD's
concurrency primitives become a distributed-systems toolkit.

## What changes

- The **queue lives outside any process** (Redis / SQS / Kafka).
- **Workers come from many machines**; pool size auto-scales.
- A task can **fail** mid-execution (worker crash) — must run somewhere
  else, but **not twice** (or be safely idempotent).
- **Priorities**, **delays**, **scheduled work** are first-class.

## Back-of-envelope

| Quantity | Estimate |
|---|---|
| Task production rate | 50K /sec peak |
| Avg task runtime | 200 ms |
| Required concurrent workers | 50K × 0.2 = **~10K workers** |
| Storage of in-flight tasks | minimal; queue depth × payload |
| Tail latency budget | p99 < 5s end-to-end |

## High-level design

<pre class="diagram">
   producer ──▶ ┌──────────────────────────────┐
                 │ Task queue                   │
                 │  - durable                   │
                 │  - visibility timeout        │
                 │  - priority lanes            │
                 │  - schedule (delayed-visible)│
                 └──────────────┬───────────────┘
                                │ poll / take
                                ▼
                       ┌──────────────────────┐
                       │ Worker fleet         │
                       │ (autoscaled)         │
                       └──────────────────────┘
                                │
                                ▼
                       ┌──────────────────┐
                       │ Result store /   │
                       │ DLQ / metrics    │
                       └──────────────────┘
</pre>

## The interesting problems

### Visibility timeout — the heart of at-least-once

The queue gives a task to a worker. If the worker crashes mid-run, the task
is never acked. The queue's **visibility timeout** says: if not acked
within T seconds, make the task visible again. Another worker picks it up.

```text
worker A: take(task) → process →  ack    (delete from queue)
worker B: take(task) → CRASH      no ack
         queue: visibility timer expires → task reappears
worker C: take(task) → process → ack
```

This is **at-least-once delivery** — the task can run more than once. The
fix is the same as every Part II chapter: **idempotency**. The task carries
an `idempotency_key`; the consumer stores `(key → done)` and skips
duplicates.

### Priority lanes

A single FIFO doesn't work when "send password reset" must beat "send
weekly newsletter to 10M people." Two patterns:

- **Multiple queues, weighted polling.** Workers poll high-priority queues
  more often than low-priority. Simple; works.
- **In-queue priority** (e.g., Redis sorted set keyed by `score = priority *
  large_constant + ts`). Strict priority; harder to operate at high
  throughput.

Production systems almost always pick **multiple queues**.

### Scheduled and delayed tasks

"Run at 9am tomorrow" or "retry in 30 seconds" are first-class needs. Two
patterns:

- **Delayed queue**: tasks have a `visible_at` timestamp; the queue makes
  them invisible until then. Redis sorted sets and SQS both support this.
- **Separate scheduler** that watches a `scheduled_tasks` table and moves
  due tasks into the main queue. Simpler to reason about; one more service.

The LLD's `submit(Runnable)` becomes `submit(task, delay=0)`.

### Worker autoscaling

The queue's depth is the signal:

```text
if queue.depth > target_depth * 1.5: scale-out workers
if queue.depth < target_depth * 0.3 and workers > min_workers: scale-in
```

Plus per-worker concurrency: each worker handles N tasks in parallel
(within its own LLD-style ThreadPool). The two-tier model — fleet-level
autoscaling + per-worker thread pool — covers throughput and latency
together.

### Poison tasks and DLQs

A task that always fails will be retried forever if you let it. After N
attempts, the queue moves it to a **dead-letter queue** for human review.
This is the same pattern as the Notification chapter, now in its purest
form: it's the universal failure mode of every async system.

### Exactly-once-ish

True exactly-once is impossible across network failure; **effectively-once
via at-least-once + idempotent consumer** is the standard. The LLD's
`Runnable` becomes a task with an explicit shape:

```text
Task {
  idempotency_key: string         // dedup window
  payload: bytes
  attempts: int
  max_attempts: int
  visible_at: timestamp
  priority: int
}
```

This is exactly the shape Celery, Sidekiq, RabbitMQ, and SQS all expose.

## What the LLD taught that still matters

- **Bounded queue = back-pressure** still applies. Now it's the queue
  service that rejects (or backs off) producers when full.
- **Worker survives a throwing task** — the same try/catch in the worker
  loop, just across machines.
- **`wait/notify` style blocking** is now a long-poll on the queue API.

## A few thoughts on choosing the queue

| Choice | When |
|---|---|
| **In-process BlockingQueue (LLD)** | Same JVM, modest scale |
| **Redis lists / streams** | Up to ~50K msg/s; ephemeral or short-retention OK |
| **SQS / RabbitMQ** | Reliable task queues; visibility + DLQ + priority built-in |
| **Kafka** | Replayable event stream; many consumer groups; very high throughput |

For a "design Celery" question, the standard answer is **Redis or RabbitMQ
as the queue, autoscaled workers, idempotent tasks, DLQ**. For event-driven
systems where many consumers need the same events, **Kafka**. The
distinction is the same one we drew in Part 0 — queue vs log.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Visibility timeout + at-least-once | Robust to worker death | Requires idempotency |
| Priority lanes via multiple queues | Simple to operate | More routing logic |
| Two-tier scaling (fleet + per-worker pool) | Throughput + latency | Two scaling axes |
| DLQ after N attempts | Don't loop forever | Manual triage |

<div class="revision" markdown="1">

**Revision card — Distributed Task System**

- The LLD's primitives become a **queue + worker fleet + result store**.
- **Visibility timeout + at-least-once** + **idempotency** is the contract
  every Part II async system uses.
- **Priority lanes** via multiple queues; **delays** via visible-after.
- **Worker autoscaling** off queue depth; **per-worker pool** for
  parallelism inside a worker.
- **DLQ for poison tasks** after N retries.
- This is the *engine* behind Notification, Ride trip events, Inventory CDC
  consumers, and every async pipeline in Part II.

</div>
