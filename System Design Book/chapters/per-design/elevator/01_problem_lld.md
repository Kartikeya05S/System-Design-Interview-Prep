<div class="title-page">
<div class="title">Elevator System</div>
<div class="subtitle">A Complete System Design — LLD + Scaling to a Smart Building Network</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

A small but interesting LLD because it's where **threads actually
run**. Each elevator is its own worker that picks up requests off
a queue, moves floor by floor, and stops to serve.

# Part I — The Problem

## Chapter 1 — What an elevator system does

```text
- Building has F floors and N elevators.
- Two request sources:
   • Internal — passenger inside selects floor.
   • External — passenger on a floor presses up/down.
- A dispatcher picks which elevator serves each request.
- Each elevator decides the order to visit its pending floors.
```

The hard parts:
1. **Dispatcher**: which elevator is best for a new request?
2. **Per-elevator scheduling**: what order to visit floors?
3. **Concurrency**: threads sharing state.

## Chapter 2 — Requirements

### Functional
- N elevators, F floors.
- Internal + external requests.
- Dispatch + per-elevator LOOK scheduling.

### Non-functional
- **Concurrent**: dispatcher + elevators are separate threads.

### Out of scope
- Predictive scheduling (ML).
- Group control.

## Chapter 3 — One sentence

> *"Per-elevator worker threads running the LOOK algorithm
> (up-then-down priority queues), with a dispatcher that scores
> elevators by distance + load."*

# Part II — Low-Level Design

## Chapter 4 — The class diagram

```text
   passenger ─▶ Building.requestElevator(src, dst)
                       │
                       ▼
              ┌────────────────────┐
              │ ElevatorController │  pick best elevator
              │ (synchronized)     │
              └─────────┬──────────┘
                        │ addRequest(src), addRequest(dst)
                        ▼
              ┌─────────────────────────┐
              │ Elevator-i (Thread)     │  loops: process pending,
              │  upRequests  (min-heap) │         move one floor,
              │  downRequests(max-heap) │         stop and notify
              │  currentFloor, direction│
              └─────────────────────────┘
```

## Chapter 5 — LOOK scheduling

Each elevator keeps **two priority queues**:
- **min-heap** for floors above (going UP).
- **max-heap** for floors below (going DOWN).

LOOK algorithm: visit floors in a sweep before reversing direction.

```java
public class Elevator extends Thread {
    private final PriorityQueue<Integer> upRequests = new PriorityQueue<>();
    private final PriorityQueue<Integer> downRequests = new PriorityQueue<>(Comparator.reverseOrder());
    private int currentFloor = 0;
    private Direction direction = Direction.IDLE;

    public synchronized void addRequest(int floor) {
        if (floor == currentFloor) return;
        if (floor > currentFloor) upRequests.offer(floor);
        else downRequests.offer(floor);
    }

    public void run() {
        while (running) {
            processRequests();
            Thread.sleep(100);   // poll
        }
    }

    private synchronized void processRequests() {
        if (upRequests.isEmpty() && downRequests.isEmpty()) {
            direction = Direction.IDLE;
            return;
        }
        if (direction == Direction.UP || direction == Direction.IDLE) {
            if (!upRequests.isEmpty()) { direction = Direction.UP; moveToNext(); }
            else if (!downRequests.isEmpty()) { direction = Direction.DOWN; moveToNext(); }
        } else {
            if (!downRequests.isEmpty()) { direction = Direction.DOWN; moveToNext(); }
            else if (!upRequests.isEmpty()) { direction = Direction.UP; moveToNext(); }
        }
    }

    private void moveToNext() {
        PriorityQueue<Integer> active = direction == Direction.UP ? upRequests : downRequests;
        int next = active.peek();
        if (next == currentFloor) { active.poll(); stopAtFloor(); }
        else { moveFloor(next > currentFloor ? 1 : -1); }
    }
}
```

**Three details:**
1. **Two heaps** for two-direction sweeps.
2. **`synchronized` on field access** (multiple threads).
3. **Polling with sleep** for simulation (production: `wait/notify`).

## Chapter 6 — Dispatcher (Strategy in disguise)

```java
private double calculateScore(Elevator elevator, ElevatorRequest req) {
    int distance = Math.abs(elevator.getCurrentFloor() - req.getSourceFloor());
    int load = elevator.getTotalRequests();
    return distance + (load * 2);   // weight load higher
}

public synchronized void submitRequest(ElevatorRequest req) {
    Elevator best = findBestElevator(req);
    if (best != null) {
        best.addRequest(req.getSourceFloor());     // pickup
        best.addRequest(req.getDestinationFloor());// destination
    }
}
```

**Notice we enqueue BOTH source and destination.** A common bug
is to only enqueue destination — then the elevator never goes
to pick the passenger up.

## Chapter 7 — Concurrency

| Race | Fix |
|---|---|
| Dispatcher + elevator reading currentFloor | All elevator state access inside `synchronized` |
| Heap mutation from two threads | Same |
| Polling sleep | Acceptable for sim; `wait/notify` upgrade |

## Chapter 8 — Tests

| Scenario | Assertion |
|---|---|
| Request floor 5 from idle | Elevator moves to 5 |
| Request floor 8 while going up to 5 | Stops at 5 first, then continues to 8 |
| Request floor 2 while going up | Goes to upper requests first; reverses for 2 |
| Two requests, two elevators | Each takes one |

## Chapter 9 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| One thread per elevator | Simple; mirrors hardware | N threads idle when no requests |
| Polling sleep | Easy to write | 100ms reaction floor |
| Simple scoring | Few lines | Suboptimal under load |

# Part III — Scaling to a Smart Building Network

## Chapter 10 — From one building to fleet (Otis / KONE)

```text
   building controller (LLD-style) ── MQTT ─▶ ┌──────────────────┐
   (real-time dispatch happens locally)        │ Telemetry gateway│
                                                └──────┬───────────┘
                                                       │
                                                       ▼
                                              ┌─────────────────┐
                                              │ Kafka (per-     │
                                              │ building topic) │
                                              └────┬────────────┘
                                                    │
              ┌─────────────────┬────────────────────┼────────────────────┐
              ▼                 ▼                    ▼                    ▼
       ┌────────────┐  ┌──────────────┐    ┌─────────────────┐  ┌──────────────┐
       │ Predictive │  │ Traffic-     │    │ Time-series DB  │  │ Alerts +     │
       │ maintenance│  │ pattern ML   │    │ (Cassandra /    │  │ dispatcher   │
       │ ML         │  │              │    │ InfluxDB)       │  │ dashboard    │
       └─────┬──────┘  └──────────────┘    └─────────────────┘  └──────────────┘
             │
             ▼
       ┌───────────────────┐
       │ Service work order│
       └───────────────────┘
```

### 10.1 Real-time dispatch stays local

The LLD's dispatcher belongs in the **building controller**, not
the cloud. Real-time decisions (which elevator goes to floor X)
must survive a network outage and respond in ~50ms.

**Recurring IoT pattern**: keep latency-sensitive control on the
edge; ship telemetry to the cloud for analytics.

### 10.2 Predictive maintenance

Each elevator's sensors stream to Kafka. A per-elevator ML model
trained on historical data + maintenance records scores each
sample for "anomaly probability". Persistent anomaly → schedule
inspection.

### 10.3 Traffic-pattern learning

Office buildings see a lunch rush; residential, after-work.
Cloud learns patterns and **pushes scheduling hints** back to
the controller (e.g., "park 2 of 4 on lobby/1F at lunch").

The LLD's `calculateScore` gains a new input: time-of-day bias.
**Strategy abstraction handles this cleanly** — swap with the
time-aware variant.

## Chapter 11 — Wrap-up

**What survives**: the per-elevator LOOK + dispatcher live in the
building controller unchanged. Cloud is analytics + intelligence,
not control.

## Chapter 12 — Revision card

<div class="revision" markdown="1">

**Revision card — Elevator**

**LLD**
- **One Thread per elevator**; each owns up/down priority queues
  for LOOK scheduling.
- **Dispatcher = pluggable scoring function** (Strategy in
  disguise).
- **Enqueue source AND destination** for each request.
- All shared elevator state guarded by the elevator's intrinsic
  lock.
- Polling with `Thread.sleep` is fine for simulation;
  `wait/notify` or `BlockingQueue` is the upgrade.

**Scale-up (smart building network)**
- **Real-time dispatch stays on the building controller** (LLD
  unchanged); cloud is analytics, not control.
- **Predictive maintenance** as Kafka consumer running per-
  elevator ML.
- **Traffic-pattern hints** feed back to dispatcher's Strategy.
- **Canary firmware rollouts** with per-elevator rollback.

**Hard part**: concurrent state access. Solved by per-elevator
intrinsic lock.

</div>

## Chapter 13 — Elevator pitch

> *"One thread per elevator; each owns up/down priority queues
> implementing the LOOK algorithm; dispatcher scores by
> distance + load (Strategy in disguise) and enqueues BOTH
> source and destination on each request. All shared state
> guarded by the elevator's lock. At fleet scale, real-time
> dispatch stays on the building controller; cloud handles
> analytics (predictive maintenance, traffic-pattern hints) via
> MQTT → Kafka."*
