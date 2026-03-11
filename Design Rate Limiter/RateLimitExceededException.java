public class RateLimitExceededException extends Exception {
    private String userId;
    private int requestsUsed;
    private int requestLimit;
    private long resetAfterMs;

    public RateLimitExceededException(String message) {
        super(message);
    }

    public RateLimitExceededException(String userId, int requestsUsed, int requestLimit, long resetAfterMs) {
        super(String.format("Rate limit exceeded for user: %s (%d/%d). Reset after: %dms",
              userId, requestsUsed, requestLimit, resetAfterMs));
        this.userId = userId;
        this.requestsUsed = requestsUsed;
        this.requestLimit = requestLimit;
        this.resetAfterMs = resetAfterMs;
    }

    public String getUserId() { return userId; }
    public int getRequestsUsed() { return requestsUsed; }
    public int getRequestLimit() { return requestLimit; }
    public long getResetAfterMs() { return resetAfterMs; }
}
