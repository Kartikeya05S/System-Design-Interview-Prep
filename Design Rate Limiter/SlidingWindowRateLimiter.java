import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

public class SlidingWindowRateLimiter extends RateLimitingStrategy {
    private final ConcurrentHashMap<String, CopyOnWriteArrayList<Long>> userRequestTimestamps;

    public SlidingWindowRateLimiter(int requestLimit, long windowDurationMs) {
        super("SlidingWindow", requestLimit, windowDurationMs);
        this.userRequestTimestamps = new ConcurrentHashMap<>();
    }

    @Override
    public RateLimitResponse allowRequest(String userId) {
        long currentTime = System.currentTimeMillis();
        long windowStart = currentTime - windowDurationMs;

        CopyOnWriteArrayList<Long> timestamps = userRequestTimestamps.computeIfAbsent(
            userId, k -> new CopyOnWriteArrayList<>());

        timestamps.removeIf(timestamp -> timestamp <= windowStart);

        int requestsInWindow = timestamps.size();

        RateLimitStatus status;
        if (requestsInWindow < requestLimit) {
            timestamps.add(currentTime);
            status = RateLimitStatus.ALLOWED;
            requestsInWindow++;
        } else {
            status = RateLimitStatus.REJECTED;
        }

        return new RateLimitResponse(userId, status, requestsInWindow, requestLimit,
                                    windowStart, currentTime + windowDurationMs);
    }

    @Override
    public RateLimitResponse getStatus(String userId) {
        long currentTime = System.currentTimeMillis();
        long windowStart = currentTime - windowDurationMs;

        if (!userRequestTimestamps.containsKey(userId)) {
            return new RateLimitResponse(userId, RateLimitStatus.ALLOWED, 0, requestLimit,
                                        windowStart, currentTime + windowDurationMs);
        }

        CopyOnWriteArrayList<Long> timestamps = userRequestTimestamps.get(userId);
        int requestsInWindow = (int) timestamps.stream().filter(timestamp -> timestamp > windowStart).count();

        RateLimitStatus status = requestsInWindow < requestLimit ? RateLimitStatus.ALLOWED : RateLimitStatus.REJECTED;

        return new RateLimitResponse(userId, status, requestsInWindow, requestLimit,
                                    windowStart, currentTime + windowDurationMs);
    }

    @Override
    public void reset(String userId) {
        userRequestTimestamps.remove(userId);
    }

    public int getActiveUserCount() {
        return userRequestTimestamps.size();
    }
}
