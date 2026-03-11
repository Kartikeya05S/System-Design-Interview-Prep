public class RateLimitRequest {
    private String userId;
    private String endpoint;
    private long requestTime;

    public RateLimitRequest() {
        this.requestTime = System.currentTimeMillis();
    }

    public RateLimitRequest(String userId) {
        this.userId = userId;
        this.requestTime = System.currentTimeMillis();
    }

    public RateLimitRequest(String userId, String endpoint) {
        this.userId = userId;
        this.endpoint = endpoint;
        this.requestTime = System.currentTimeMillis();
    }

    public String getUserId() { return userId; }
    public void setUserId(String userId) { this.userId = userId; }
    public String getEndpoint() { return endpoint; }
    public void setEndpoint(String endpoint) { this.endpoint = endpoint; }
    public long getRequestTime() { return requestTime; }
    public void setRequestTime(long requestTime) { this.requestTime = requestTime; }

    @Override
    public String toString() {
        return String.format("RateLimitRequest{userId='%s', endpoint='%s', requestTime=%d}",
                           userId, endpoint, requestTime);
    }
}
