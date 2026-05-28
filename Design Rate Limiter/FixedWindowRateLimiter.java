import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public class FixedWindowRateLimiter extends RateLimitingStrategy {
    private final ConcurrentHashMap<String, Long> userWindowStartMap;
    private final ConcurrentHashMap<String, AtomicInteger> userRequestCountMap;

    public FixedWindowRateLimiter(int requestLimit, long windowDurationMs) {
        super("FixedWindow", requestLimit, windowDurationMs);
        this.userWindowStartMap = new ConcurrentHashMap<>();
        this.userRequestCountMap = new ConcurrentHashMap<>();
    }

    // synchronized so the window-reset + count-increment is one atomic step.
    @Override
    public synchronized RateLimitResponse allowRequest(String userId) {
        long currentTime = System.currentTimeMillis();

        userWindowStartMap.putIfAbsent(userId, currentTime);
        userRequestCountMap.putIfAbsent(userId, new AtomicInteger(0));

        long windowStart = userWindowStartMap.get(userId);
        long windowEnd = windowStart + windowDurationMs;

        if (currentTime >= windowEnd) {
            userWindowStartMap.put(userId, currentTime);
            userRequestCountMap.put(userId, new AtomicInteger(0));
            windowStart = currentTime;
            windowEnd = currentTime + windowDurationMs;
        }

        AtomicInteger requestCount = userRequestCountMap.get(userId);
        int currentCount = requestCount.incrementAndGet();

        RateLimitStatus status = currentCount <= requestLimit ? RateLimitStatus.ALLOWED : RateLimitStatus.REJECTED;

        return new RateLimitResponse(userId, status, currentCount, requestLimit, windowStart, windowEnd);
    }

    @Override
    public RateLimitResponse getStatus(String userId) {
        long currentTime = System.currentTimeMillis();
        
        if (!userWindowStartMap.containsKey(userId)) {
            return new RateLimitResponse(userId, RateLimitStatus.ALLOWED, 0, requestLimit, 
                                        currentTime, currentTime + windowDurationMs);
        }

        long windowStart = userWindowStartMap.get(userId);
        long windowEnd = windowStart + windowDurationMs;

        if (currentTime >= windowEnd) {
            return new RateLimitResponse(userId, RateLimitStatus.ALLOWED, 0, requestLimit,
                                        currentTime, currentTime + windowDurationMs);
        }

        int count = userRequestCountMap.get(userId).get();
        RateLimitStatus status = count < requestLimit ? RateLimitStatus.ALLOWED : RateLimitStatus.REJECTED;

        return new RateLimitResponse(userId, status, count, requestLimit, windowStart, windowEnd);
    }

    @Override
    public void reset(String userId) {
        userWindowStartMap.remove(userId);
        userRequestCountMap.remove(userId);
    }

    public int getActiveUserCount() {
        return userWindowStartMap.size();
    }
}
