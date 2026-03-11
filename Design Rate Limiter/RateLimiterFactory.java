public class RateLimiterFactory {
    public enum LimiterType {
        FIXED_WINDOW,
        SLIDING_WINDOW,
        TOKEN_BUCKET
    }

    public static RateLimitingStrategy createLimiter(LimiterType type, int requestLimit, long windowDurationMs) {
        switch (type) {
            case FIXED_WINDOW:
                return new FixedWindowRateLimiter(requestLimit, windowDurationMs);
            case SLIDING_WINDOW:
                return new SlidingWindowRateLimiter(requestLimit, windowDurationMs);
            case TOKEN_BUCKET:
                return new TokenBucketRateLimiter(requestLimit, windowDurationMs);
            default:
                throw new IllegalArgumentException("Unsupported limiter type: " + type);
        }
    }

    public static RateLimitingStrategy createDefault() {
        return createLimiter(LimiterType.FIXED_WINDOW, 100, 60_000);
    }
}
