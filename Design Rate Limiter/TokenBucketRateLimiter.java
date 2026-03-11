import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public class TokenBucketRateLimiter extends RateLimitingStrategy {
    private final ConcurrentHashMap<String, AtomicInteger> userTokenMap;
    private final ConcurrentHashMap<String, Long> userLastRefillMap;
    private final double refillRatePerMs;
    private final int bucketCapacity;

    public TokenBucketRateLimiter(int requestLimit, long windowDurationMs) {
        super("TokenBucket", requestLimit, windowDurationMs);
        this.bucketCapacity = requestLimit;
        this.refillRatePerMs = (double) requestLimit / windowDurationMs;
        this.userTokenMap = new ConcurrentHashMap<>();
        this.userLastRefillMap = new ConcurrentHashMap<>();
    }

    private void refillTokens(String userId, long currentTime) {
        long lastRefill = userLastRefillMap.getOrDefault(userId, currentTime);
        long elapsedMs = currentTime - lastRefill;
        int tokensToAdd = (int) (elapsedMs * refillRatePerMs);
        
        if (tokensToAdd > 0) {
            AtomicInteger tokenCount = userTokenMap.get(userId);
            int newCount = Math.min(tokenCount.addAndGet(tokensToAdd), bucketCapacity);
            userLastRefillMap.put(userId, currentTime);
        }
    }

    @Override
    public RateLimitResponse allowRequest(String userId) {
        long currentTime = System.currentTimeMillis();
        
        userTokenMap.putIfAbsent(userId, new AtomicInteger(bucketCapacity));
        userLastRefillMap.putIfAbsent(userId, currentTime);

        refillTokens(userId, currentTime);

        AtomicInteger tokenCount = userTokenMap.get(userId);
        int currentTokens = tokenCount.get();

        RateLimitStatus status;
        if (currentTokens > 0) {
            tokenCount.decrementAndGet();
            status = RateLimitStatus.ALLOWED;
        } else {
            status = RateLimitStatus.REJECTED;
        }

        int tokensRemaining = tokenCount.get();
        return new RateLimitResponse(userId, status, bucketCapacity - tokensRemaining,
                                    requestLimit, currentTime - windowDurationMs,
                                    currentTime + windowDurationMs);
    }

    @Override
    public RateLimitResponse getStatus(String userId) {
        long currentTime = System.currentTimeMillis();
        
        if (!userTokenMap.containsKey(userId)) {
            return new RateLimitResponse(userId, RateLimitStatus.ALLOWED, 0, requestLimit,
                                        currentTime - windowDurationMs, currentTime + windowDurationMs);
        }

        refillTokens(userId, currentTime);

        int tokensRemaining = userTokenMap.get(userId).get();
        RateLimitStatus status = tokensRemaining > 0 ? RateLimitStatus.ALLOWED : RateLimitStatus.REJECTED;

        return new RateLimitResponse(userId, status, bucketCapacity - tokensRemaining, requestLimit,
                                    currentTime - windowDurationMs, currentTime + windowDurationMs);
    }

    @Override
    public void reset(String userId) {
        userTokenMap.remove(userId);
        userLastRefillMap.remove(userId);
    }

    public int getActiveUserCount() {
        return userTokenMap.size();
    }
}
