public class ElevatorRequest {
    private int destinationFloor;
    private RequestType requestType;
    private int sourceFloor;
    private long requestTime;
    private String requestId;

    public ElevatorRequest(int sourceFloor, int destinationFloor, RequestType requestType) {
        this.sourceFloor = sourceFloor;
        this.destinationFloor = destinationFloor;
        this.requestType = requestType;
        this.requestTime = System.currentTimeMillis();
        this.requestId = generateRequestId();
    }

    public int getDestinationFloor() {
        return destinationFloor;
    }

    public RequestType getRequestType() {
        return requestType;
    }

    public int getSourceFloor() {
        return sourceFloor;
    }

    public long getRequestTime() {
        return requestTime;
    }

    public String getRequestId() {
        return requestId;
    }

    private String generateRequestId() {
        return "REQ_" + System.nanoTime();
    }

    @Override
    public String toString() {
        return "Request{" + requestId + 
               ", from=" + sourceFloor + 
               ", to=" + destinationFloor + 
               ", type=" + requestType + '}';
    }
}
