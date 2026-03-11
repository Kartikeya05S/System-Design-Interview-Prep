# Elevator System - Low Level Design

A minimal but complete Elevator System that demonstrates concurrent operation of multiple elevators with intelligent request dispatching, real-time updates, and scalable architecture.

## Features

✅ **Multiple Elevators** operating concurrently with independent threads  
✅ **Internal & External Requests** from cabin buttons and hall buttons  
✅ **Intelligent Dispatching** assigns requests to the nearest, least-loaded elevator  
✅ **SCAN Algorithm** for efficient floor visit ordering (directional movement)  
✅ **Real-time Updates** display elevator status, floor, and direction  
✅ **Thread-Safe Operations** using synchronized methods for concurrent access  
✅ **Concurrency Handling** multiple simultaneous requests without conflicts  
✅ **Observer Pattern** for real-time status updates  

## Architecture

### Core Classes

| Class | Responsibility |
|-------|-----------------|
| `Elevator` | Represents a single elevator; runs as a separate thread |
| `ElevatorController` | Manages all elevators and dispatches requests |
| `Building` | Main facade; orchestrates the entire system |
| `ElevatorRequest` | Encapsulates a floor request |
| `ElevatorObserver` | Interface for real-time status updates |

### Enums

| Enum | Purpose |
|------|---------|
| `Direction` | UP, DOWN, IDLE |
| `RequestType` | INTERNAL (cabin), EXTERNAL (hall) |

### Request Dispatching Algorithm

```
1. Request arrives at ElevatorController
2. Calculate score for each elevator:
   score = distance + (load * 2)
   - Distance: |current_floor - request_floor|
   - Load: number of pending requests * 2 (weight)
3. Assign to elevator with lowest score
4. Elevator processes requests using SCAN algorithm
```

### Elevator Movement Logic (SCAN Algorithm)

```
WHILE elevator has requests:
  IF direction == UP:
    - Visit all UP requests in ascending order
    - When no more UP requests, switch to DOWN
  ELSE (direction == DOWN):
    - Visit all DOWN requests in descending order
    - When no more DOWN requests, switch to UP
  STOP at each requested floor (door open/close)
```

### Concurrency Model

```
┌─────────────────────────────────────┐
│         Building                    │
└──────────┬──────────────────────────┘
           │ requests
┌──────────▼──────────────────────────┐
│    ElevatorController               │
│  (Dispatcher & Scheduler)           │
└──────────┬──────────────────────────┘
           │ manages
    ┌──────┼──────┬─────────┐
    │      │      │         │
┌───▼──┐ ┌─▼───┐ ┌──▼──┐ ┌─▼────┐
│Elev-0│ │Elev-1│ │Elev-2│ │...   │
└──────┘ └──────┘ └──────┘ └──────┘
(Thread) (Thread) (Thread) (Thread)
```

## Usage

Compile all Java files:
```bash
cd "Design Elevator System"
javac *.java
```

Run the demo:
```bash
java ElevatorSystemDemo
```

## Sample Output

```
[BUILDING] Initialized with 10 floors and 3 elevators

========== TEST 1: Internal Requests ==========

[BUILDING] New INTERNAL request: Request{REQ_123, from=0, to=5, type=INTERNAL}
[DISPATCHER] Assigned Request to Elevator-0
[BUILDING] New INTERNAL request: Request{REQ_124, from=2, to=8, type=INTERNAL}
[DISPATCHER] Assigned Request to Elevator-1

========== ELEVATOR SYSTEM STATUS ==========
  Elevator-0 [Floor: 2, Dir: UP, Requests: 1]
  Elevator-1 [Floor: 3, Dir: UP, Requests: 1]
  Elevator-2 [Floor: 0, Dir: IDLE, Requests: 0]
  Pending Requests: 0
```

## Key Design Decisions

| Decision | Rationale |
|----------|-----------|
| **Thread per Elevator** | Independent concurrent movement, realistic simulation |
| **Priority Queues (UP/DOWN)** | Efficient ordering for SCAN algorithm |
| **Synchronized Methods** | Thread-safe access to elevator state |
| **Score-based Dispatching** | Balances proximity and load fairly |
| **Observer Pattern** | Decouples display logic from elevator logic |
| **Separate Queues** | UP and DOWN requests processed independently |

## Functional Requirements Coverage

| Requirement | Implementation |
|-------------|-----------------|
| Multiple elevators | `Elevator` thread per elevator |
| Internal/External requests | `RequestType` enum distinction |
| Intelligent assignment | Score-based dispatching algorithm |
| Simulate behaviors | Threads handle movement with delays |
| Real-time updates | Status printed at each floor change |

## Non-Functional Requirements Coverage

| Requirement | Implementation |
|-------------|-----------------|
| **Modularity** | Clear separation: Building → Controller → Elevators |
| **Scalability** | Easy to add floors/elevators without code changes |
| **Concurrency** | Thread-safe with synchronized collections and methods |
| **Responsiveness** | Threads react immediately to new requests |
| **Maintainability** | Clean interfaces, single responsibility principle |

## Extension Points

### Adding Load Capacity
```java
public class Elevator extends Thread {
    private int capacity = 10;
    private List<Passenger> passengers = new ArrayList<>();
    
    public boolean canAddPassenger() {
        return passengers.size() < capacity;
    }
}
```

### Adding Priority Levels
```java
public class PriorityRequest extends ElevatorRequest {
    private int priority; // 0-5, higher = more urgent
    
    public int getPriority() { return priority; }
}
```

### Adding Request History
```java
public class Building {
    private List<ElevatorRequest> completedRequests = new ArrayList<>();
    
    public void completeRequest(ElevatorRequest req) {
        completedRequests.add(req);
    }
}
```

### Adding Power Saving Mode
```java
public class Elevator extends Thread {
    public void enterPowerSavingMode() {
        currentDirection = Direction.DOWN;
        moveToFloor(0); // Return to ground floor
    }
}
```

## Performance Characteristics

- **Request Processing**: O(log n) for request addition to queue
- **Elevator Assignment**: O(m) where m = number of elevators
- **Floor Traversal**: Simulated with sleep() - 1 second per floor
- **Concurrency**: m elevator threads + main thread
- **Memory**: O(m × f) where m = elevators, f = max pending requests

## Limitations (For Minimal Design)

- No passenger capacity tracking
- No request priority levels
- No real wait time calculations
- No energy optimization
- No emergency scenarios
- No door open/close simulation details

These can all be added as extensions without breaking core logic.

## Testing Scenarios

The demo includes:
1. Internal requests from cabin
2. External requests from hall
3. Mixed concurrent requests
4. High-load scenario
5. Real-time movement observation
