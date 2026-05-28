import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Sliding window log: keep the timestamps of recent requests per user and
 * count how many fall inside the trailing window. More accurate than a fixed
 * window (no burst at the window boundary), at the cost of storing timestamps.
 */
public class SlidingWindowRateLimiter extends RateLimitingStrategy {
    private final Map<String, Deque<Long>> userRequestTimestamps;

    public SlidingWindowRateLimiter(int requestLimit, long windowDurationMs) {
        super("SlidingWindow", requestLimit, windowDurationMs);
        this.userRequestTimestamps = new ConcurrentHashMap<>();
    }

    // synchronized so prune + count + add happen atomically — otherwise two
    // threads could both pass the limit check and both record a request.
    @Override
    public synchronized RateLimitResponse allowRequest(String userId) {
        long now = System.currentTimeMillis();
        long windowStart = now - windowDurationMs;

        Deque<Long> timestamps = userRequestTimestamps.computeIfAbsent(userId, k -> new ArrayDeque<>());
        // Drop timestamps that have aged out of the window (oldest are at the head).
        while (!timestamps.isEmpty() && timestamps.peekFirst() <= windowStart) {
            timestamps.pollFirst();
        }

        RateLimitStatus status;
        if (timestamps.size() < requestLimit) {
            timestamps.addLast(now);
            status = RateLimitStatus.ALLOWED;
        } else {
            status = RateLimitStatus.REJECTED;
        }

        return new RateLimitResponse(userId, status, timestamps.size(), requestLimit,
                windowStart, now + windowDurationMs);
    }

    @Override
    public synchronized RateLimitResponse getStatus(String userId) {
        long now = System.currentTimeMillis();
        long windowStart = now - windowDurationMs;

        Deque<Long> timestamps = userRequestTimestamps.get(userId);
        int count = 0;
        if (timestamps != null) {
            for (long ts : timestamps) {
                if (ts > windowStart) {
                    count++;
                }
            }
        }

        RateLimitStatus status = count < requestLimit ? RateLimitStatus.ALLOWED : RateLimitStatus.REJECTED;
        return new RateLimitResponse(userId, status, count, requestLimit, windowStart, now + windowDurationMs);
    }

    @Override
    public synchronized void reset(String userId) {
        userRequestTimestamps.remove(userId);
    }

    public int getActiveUserCount() {
        return userRequestTimestamps.size();
    }
}
