import java.util.*;

public class ElevatorController {
    private List<Elevator> elevators;
    private Queue<ElevatorRequest> requestQueue;

    public ElevatorController(int elevatorCount, int totalFloors) {
        this.elevators = new ArrayList<>();
        this.requestQueue = new LinkedList<>();

        // Initialize elevators
        for (int i = 0; i < elevatorCount; i++) {
            Elevator elevator = new Elevator(i, totalFloors);
            elevators.add(elevator);
            elevator.start();
        }
    }

    public synchronized void submitRequest(ElevatorRequest request) {
        requestQueue.offer(request);
        Elevator bestElevator = findBestElevator(request);
        if (bestElevator != null) {
            System.out.println("[DISPATCHER] Assigned " + request + " to Elevator-" + bestElevator.getElevatorId());
            // Visit the pickup floor first, then the destination (SCAN orders them).
            bestElevator.addRequest(request.getSourceFloor());
            bestElevator.addRequest(request.getDestinationFloor());
        }
    }

    private Elevator findBestElevator(ElevatorRequest request) {
        Elevator bestElevator = null;
        double bestScore = Double.MAX_VALUE;

        for (Elevator elevator : elevators) {
            double score = calculateScore(elevator, request);
            if (score < bestScore) {
                bestScore = score;
                bestElevator = elevator;
            }
        }

        return bestElevator;
    }

    private double calculateScore(Elevator elevator, ElevatorRequest request) {
        int distance = Math.abs(elevator.getCurrentFloor() - request.getSourceFloor());
        int load = elevator.getTotalRequests();

        // Priority: 1. Least distance, 2. Least load
        // Score = distance + (load * 2) to weight load higher
        return distance + (load * 2);
    }

    public synchronized void displayStatus() {
        System.out.println("\n========== ELEVATOR SYSTEM STATUS ==========");
        for (Elevator elevator : elevators) {
            System.out.println("  " + elevator.toString());
        }
        System.out.println("  Pending Requests: " + requestQueue.size());
        System.out.println();
    }

    public synchronized void shutdown() {
        System.out.println("[CONTROLLER] Shutting down all elevators...");
        for (Elevator elevator : elevators) {
            elevator.shutdown();
        }
    }
}
