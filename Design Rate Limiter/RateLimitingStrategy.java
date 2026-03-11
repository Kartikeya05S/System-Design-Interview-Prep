public abstract class RateLimitingStrategy {
    protected String strategyName;
    protected int requestLimit;
    protected long windowDurationMs;

    public RateLimitingStrategy(String strategyName, int requestLimit, long windowDurationMs) {
        this.strategyName = strategyName;
        this.requestLimit = requestLimit;
        this.windowDurationMs = windowDurationMs;
    }

    public abstract RateLimitResponse allowRequest(String userId);
    public abstract void reset(String userId);
    public abstract RateLimitResponse getStatus(String userId);

    public String getStrategyName() { return strategyName; }
    public int getRequestLimit() { return requestLimit; }
    public long getWindowDurationMs() { return windowDurationMs; }
}
