public class Building {
    private int totalFloors;
    private ElevatorController elevatorController;

    public Building(int totalFloors, int elevatorCount) {
        this.totalFloors = totalFloors;
        this.elevatorController = new ElevatorController(elevatorCount, totalFloors);
        System.out.println("[BUILDING] Initialized with " + totalFloors + " floors and " + 
                         elevatorCount + " elevators\n");
    }

    public void requestElevator(int sourceFloor, int destinationFloor, RequestType requestType) {
        if (sourceFloor < 0 || sourceFloor >= totalFloors || 
            destinationFloor < 0 || destinationFloor >= totalFloors) {
            System.out.println("[ERROR] Invalid floor numbers");
            return;
        }

        if (sourceFloor == destinationFloor) {
            System.out.println("[ERROR] Source and destination are the same");
            return;
        }

        ElevatorRequest request = new ElevatorRequest(sourceFloor, destinationFloor, requestType);
        System.out.println("[BUILDING] New " + requestType + " request: " + request);
        elevatorController.submitRequest(request);
    }

    public void displayStatus() {
        elevatorController.displayStatus();
    }

    public void shutdown() {
        elevatorController.shutdown();
    }
}
