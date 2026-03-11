import java.util.*;
import java.util.concurrent.*;

public class Elevator extends Thread {
    private int elevatorId;
    private int currentFloor;
    private Direction currentDirection;
    private PriorityQueue<Integer> upRequests;      // Floors to visit going UP
    private PriorityQueue<Integer> downRequests;    // Floors to visit going DOWN
    private boolean isMoving;
    private boolean isRunning;
    private final int TOTAL_FLOORS;
    private final int FLOOR_TRAVEL_TIME = 1000;    // 1 second per floor
    private ElevatorObserver observer;

    public Elevator(int elevatorId, int totalFloors) {
        this.elevatorId = elevatorId;
        this.currentFloor = 0;
        this.currentDirection = Direction.IDLE;
        this.upRequests = new PriorityQueue<>();
        this.downRequests = new PriorityQueue<>();
        this.isMoving = false;
        this.isRunning = true;
        this.TOTAL_FLOORS = totalFloors;
        this.setName("Elevator-" + elevatorId);
    }

    public void setObserver(ElevatorObserver observer) {
        this.observer = observer;
    }

    public synchronized void addRequest(int floor) {
        if (floor < 0 || floor >= TOTAL_FLOORS) {
            System.out.println("[ELEVATOR-" + elevatorId + "] Invalid floor: " + floor);
            return;
        }

        if (floor == currentFloor) {
            return; // Already at this floor
        }

        // Add to appropriate queue based on direction
        if (floor > currentFloor) {
            upRequests.offer(floor);
        } else {
            downRequests.offer(floor);
        }

        notifyObserver();
    }

    @Override
    public void run() {
        while (isRunning) {
            try {
                processRequests();
                Thread.sleep(100); // Small delay to check for new requests
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private synchronized void processRequests() {
        // If no requests, stay idle
        if (upRequests.isEmpty() && downRequests.isEmpty()) {
            currentDirection = Direction.IDLE;
            notifyObserver();
            return;
        }

        // Decide direction: continue current direction or switch
        if (currentDirection == Direction.UP || currentDirection == Direction.IDLE) {
            if (!upRequests.isEmpty()) {
                currentDirection = Direction.UP;
                moveToNextFloor();
            } else if (!downRequests.isEmpty()) {
                currentDirection = Direction.DOWN;
                moveToNextFloor();
            }
        } else if (currentDirection == Direction.DOWN) {
            if (!downRequests.isEmpty()) {
                currentDirection = Direction.DOWN;
                moveToNextFloor();
            } else if (!upRequests.isEmpty()) {
                currentDirection = Direction.UP;
                moveToNextFloor();
            }
        }
    }

    private void moveToNextFloor() {
        PriorityQueue<Integer> activeRequests = currentDirection == Direction.UP ? upRequests : downRequests;

        if (activeRequests.isEmpty()) {
            return;
        }

        int nextFloor = activeRequests.peek();

        if (nextFloor == currentFloor) {
            // Arrived at destination
            activeRequests.poll();
            stopAtFloor();
        } else if (nextFloor > currentFloor) {
            // Move up
            moveFloor(1);
        } else {
            // Move down
            moveFloor(-1);
        }
    }

    private void moveFloor(int direction) {
        try {
            isMoving = true;
            Thread.sleep(FLOOR_TRAVEL_TIME);
            currentFloor += direction;
            notifyObserver();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            isMoving = false;
        }
    }

    private void stopAtFloor() {
        System.out.println("[ELEVATOR-" + elevatorId + "] Stopped at floor: " + currentFloor + " (Doors opening/closing)");
        try {
            Thread.sleep(500); // Door opening/closing time
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        notifyObserver();
    }

    private void notifyObserver() {
        if (observer != null) {
            observer.update(this);
        }
    }

    public synchronized int getElevatorId() {
        return elevatorId;
    }

    public synchronized int getCurrentFloor() {
        return currentFloor;
    }

    public synchronized Direction getCurrentDirection() {
        return currentDirection;
    }

    public synchronized int getUpRequestCount() {
        return upRequests.size();
    }

    public synchronized int getDownRequestCount() {
        return downRequests.size();
    }

    public synchronized int getTotalRequests() {
        return upRequests.size() + downRequests.size();
    }

    public synchronized double getLoad() {
        return (getTotalRequests() * 100.0) / TOTAL_FLOORS;
    }

    public synchronized void shutdown() {
        isRunning = false;
    }

    @Override
    public String toString() {
        return String.format("Elevator-%d [Floor: %d, Dir: %s, Requests: %d]",
                elevatorId, currentFloor, currentDirection, getTotalRequests());
    }
}
