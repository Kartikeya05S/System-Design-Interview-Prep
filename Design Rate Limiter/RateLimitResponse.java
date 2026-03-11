public class RateLimitResponse {
    private String userId;
    private RateLimitStatus status;
    private int requestsUsed;
    private int requestLimit;
    private long windowStartTime;
    private long windowEndTime;
    private long resetAfterMs;
    private String message;

    public RateLimitResponse() {
    }

    public RateLimitResponse(String userId, RateLimitStatus status, int requestsUsed, 
                            int requestLimit, long windowStartTime, long windowEndTime) {
        this.userId = userId;
        this.status = status;
        this.requestsUsed = requestsUsed;
        this.requestLimit = requestLimit;
        this.windowStartTime = windowStartTime;
        this.windowEndTime = windowEndTime;
        this.resetAfterMs = Math.max(0, windowEndTime - System.currentTimeMillis());
        this.message = status == RateLimitStatus.ALLOWED ? "Request allowed" : "Rate limit exceeded";
    }

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public RateLimitStatus getStatus() { return status; }
    public void setStatus(RateLimitStatus status) { this.status = status; }
    public int getRequestsUsed() { return requestsUsed; }
    public void setRequestsUsed(int requestsUsed) { this.requestsUsed = requestsUsed; }
    public int getRequestLimit() { return requestLimit; }
    public void setRequestLimit(int requestLimit) { this.requestLimit = requestLimit; }
    public long getWindowStartTime() { return windowStartTime; }
    public void setWindowStartTime(long windowStartTime) { this.windowStartTime = windowStartTime; }
    public long getWindowEndTime() { return windowEndTime; }
    public void setWindowEndTime(long windowEndTime) { this.windowEndTime = windowEndTime; }
    public long getResetAfterMs() { return resetAfterMs; }
    public void setResetAfterMs(long resetAfterMs) { this.resetAfterMs = resetAfterMs; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }

    @Override
    public String toString() {
        return String.format("RateLimitResponse{userId='%s', status=%s, requestsUsed=%d/%d, resetAfterMs=%dms, message='%s'}",
            userId, status, requestsUsed, requestLimit, resetAfterMs, message);
    }
}
