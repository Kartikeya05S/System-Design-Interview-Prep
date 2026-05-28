# Elevator System

A small but interesting LLD because it's the only one in Part I where threads
**actually run**. Each elevator is its own worker that picks up requests off
a queue, moves floor by floor, and stops to serve. The repo's design is a
sound LOOK-algorithm simulation; this chapter walks the model and its limits.

## Requirements

- A building with **N elevators** and **F floors**.
- Two request sources: **internal** (a passenger inside selects a floor) and
  **external** (a passenger on a floor presses up/down).
- A **dispatcher** picks which elevator serves a request.
- Each elevator decides how to order its pending floor-visits.

## The hard part

Two things, separately:

1. **Dispatcher scoring** — given the elevators' positions/directions, which
   one is the best fit for a new request?
2. **Per-elevator scheduling** — once an elevator has a set of pending floors,
   what order should it visit them in?

The whole simulation runs concurrently: the dispatcher and each elevator are
separate threads, communicating through shared queues.

## Design

| Class | Role |
|---|---|
| `Building` | Owns the controller; entry point. |
| `ElevatorController` | The dispatcher — picks best elevator per request. |
| `Elevator` (extends `Thread`) | One worker; owns its pending floors. |
| `ElevatorRequest` | A `(source, destination, type)` triple. |
| `Direction`, `RequestType`, `ElevatorObserver` | Enums + an Observer hook. |

<pre class="diagram">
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
              └─────────────────────────┘
</pre>

## Pattern: Observer + per-elevator queue (LOOK scheduling)

Each elevator keeps **two priority queues**: a min-heap for floors above it
(go up), a max-heap for floors below it (go down). This is the LOOK
algorithm — visit floors in a sweep before reversing direction. Elevators in
the repo also accept an `ElevatorObserver` so the UI / monitor can react to
movements.

## Dispatcher scoring

The repo uses a simple cost function:

```java
private double calculateScore(Elevator elevator, ElevatorRequest req) {
    int distance = Math.abs(elevator.getCurrentFloor() - req.getSourceFloor());
    int load     = elevator.getTotalRequests();
    return distance + (load * 2);   // weight load higher
}
```

A small heuristic — but the structure is what matters: extend `calculateScore`
with direction-awareness, predictive load, or floor-priority and the rest of
the system doesn't change. Like ride matching, **the dispatcher is a Strategy
in disguise.**

## Pickup vs destination — the subtle bug

The natural mistake is to only add the *destination* floor to the chosen
elevator. Then the elevator never visits the *source* — the passenger never
gets picked up. Both must be enqueued:

```java
public synchronized void submitRequest(ElevatorRequest req) {
    Elevator best = findBestElevator(req);
    if (best != null) {
        best.addRequest(req.getSourceFloor());        // go pick up
        best.addRequest(req.getDestinationFloor());   // then drop off
    }
}
```

The LOOK queues will order these correctly along the elevator's path.

## Per-elevator scheduling (LOOK)

Inside the elevator thread, the run loop is:

```java
while (running) {
    processRequests();        // pick the right queue, move one floor or stop
    Thread.sleep(100);        // small polling delay
}
```

`processRequests` picks the currently active queue based on direction. If
going up, peek at min(upRequests); if equal to current floor, stop and serve;
otherwise step one floor toward it. When upRequests empties, switch to
downRequests (and vice versa). This is the LOOK / SCAN algorithm in 30 lines.

## Concurrency: shared state across two threads

The dispatcher thread and each elevator thread share the elevator's queues
and its current-floor field. Two cheap, correct moves:

- **All field reads and writes inside `synchronized` methods** on the elevator.
  The repo's `Elevator` does this — `addRequest`, `processRequests`,
  `getCurrentFloor`, etc. all hold the elevator's intrinsic lock.
- **Polling with a small sleep** instead of busy-waiting. The cost is a
  ≤100 ms latency floor on direction changes — acceptable for a simulation
  and easy to explain. For production-grade you'd use `Object.wait/notify`
  (or `BlockingQueue.take`) instead of `Thread.sleep` polling.

## What this isn't

A real elevator group controller is a small ML problem (predictive demand,
zone strategies, peak modes). For LLD the simulation is enough — and the
real interview value is **showing you can reason about threads sharing
state**. Most candidates fall into one of two traps: forget `synchronized`
entirely, or sprinkle it on every method without thinking about which fields
are actually shared.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| One thread per elevator | Simple model; mirrors real hardware | N threads even for an idle building |
| Polling with sleep | Easy to write and explain | 100ms reaction latency |
| Simple scoring | Few lines, easy to extend | Suboptimal under heavy load |

<div class="revision" markdown="1">

**Revision card — Elevator**

- **One Thread per elevator**; each owns up/down priority queues for LOOK
  scheduling.
- **Dispatcher = pluggable scoring function** (Strategy in disguise).
- **Enqueue source AND destination** for each request, in that order.
- All shared elevator state guarded by the elevator's intrinsic lock.
- Polling with `Thread.sleep` is fine for a simulation; `wait/notify` or
  `BlockingQueue` is the upgrade.

</div>
