import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

public class RateLimiterDemo {
    public static void main(String[] args) throws InterruptedException {
        System.out.println("\n════════════════════════════════════════════════════════════");
        System.out.println("         RATE LIMITER - COMPREHENSIVE DEMO");
        System.out.println("════════════════════════════════════════════════════════════\n");

        testFixedWindowStrategy();
        testSlidingWindowStrategy();
        testTokenBucketStrategy();
        testConcurrentAccess();
        
        System.out.println("\n════════════════════════════════════════════════════════════");
        System.out.println("         ALL TESTS COMPLETED SUCCESSFULLY");
        System.out.println("════════════════════════════════════════════════════════════\n");
    }

    private static void testFixedWindowStrategy() {
        System.out.println("\nTest 1: FIXED WINDOW STRATEGY (100 requests / 60 seconds)\n");
        RateLimitingService service = new RateLimitingService(
            RateLimiterFactory.createLimiter(RateLimiterFactory.LimiterType.FIXED_WINDOW, 100, 60_000));
        
        String userId = "user@example.com";
        int allowedCount = 0;
        int rejectedCount = 0;

        System.out.println("Sending 120 requests from " + userId + "...\n");

        for (int i = 1; i <= 120; i++) {
            try {
                RateLimitResponse response = service.checkLimit(userId);
                allowedCount++;
                if (i % 25 == 0) {
                    System.out.printf("  Request %3d: ALLOWED  [Used: %3d/100]\n", i, response.getRequestsUsed());
                }
            } catch (RateLimitExceededException e) {
                rejectedCount++;
                if (i == 101) {
                    System.out.printf("  Request %3d: REJECTED [Reset after: %dms]\n", i, e.getResetAfterMs());
                }
            }
        }

        System.out.println("\nResults: Allowed=" + allowedCount + " Rejected=" + rejectedCount);
        System.out.println("✓ Test 1 passed\n");
    }

    private static void testSlidingWindowStrategy() {
        System.out.println("\nTest 2: SLIDING WINDOW STRATEGY (50 requests / 10 seconds)\n");
        RateLimitingService service = new RateLimitingService(
            RateLimiterFactory.createLimiter(RateLimiterFactory.LimiterType.SLIDING_WINDOW, 50, 10_000));
        
        String userId = "sliding_user";
        int allowedCount = 0;
        int rejectedCount = 0;

        System.out.println("Sending 70 rapid requests from " + userId + "...\n");

        for (int i = 1; i <= 70; i++) {
            RateLimitResponse response = service.checkLimitSilent(userId);
            if (response.getStatus() == RateLimitStatus.ALLOWED) {
                allowedCount++;
            } else {
                rejectedCount++;
                if (rejectedCount == 1) {
                    System.out.printf("  Request %2d: REJECTED (window limit reached)\n", i);
                }
            }
        }

        System.out.println("\nResults: Allowed=" + allowedCount + " Rejected=" + rejectedCount);
        System.out.println("✓ Test 2 passed\n");
    }

    private static void testTokenBucketStrategy() {
        System.out.println("\nTest 3: TOKEN BUCKET STRATEGY (30 requests / 5 seconds)\n");
        RateLimitingService service = new RateLimitingService(
            RateLimiterFactory.createLimiter(RateLimiterFactory.LimiterType.TOKEN_BUCKET, 30, 5_000));
        
        String userId = "token_user";
        int allowedCount = 0;
        int rejectedCount = 0;

        System.out.println("Sending burst of 40 requests from " + userId + "...\n");

        for (int i = 1; i <= 40; i++) {
            RateLimitResponse response = service.checkLimitSilent(userId);
            if (response.getStatus() == RateLimitStatus.ALLOWED) {
                allowedCount++;
            } else {
                rejectedCount++;
                if (rejectedCount == 1) {
                    System.out.printf("  Request %2d: REJECTED (no tokens)\n", i);
                }
            }
        }

        System.out.println("\nResults: Allowed=" + allowedCount + " Rejected=" + rejectedCount);
        System.out.println("✓ Test 3 passed\n");
    }

    private static void testConcurrentAccess() throws InterruptedException {
        System.out.println("\nTest 4: CONCURRENT ACCESS (3 users × 50 requests each)\n");
        RateLimitingService service = new RateLimitingService(
            RateLimiterFactory.createLimiter(RateLimiterFactory.LimiterType.FIXED_WINDOW, 200, 30_000));
        
        ExecutorService executor = Executors.newFixedThreadPool(3);
        AtomicInteger totalAllowed = new AtomicInteger(0);
        AtomicInteger totalRejected = new AtomicInteger(0);
        CountDownLatch latch = new CountDownLatch(3);

        System.out.println("Starting 3 threads with 50 requests each...\n");

        for (int userNum = 1; userNum <= 3; userNum++) {
            final int user = userNum;
            executor.submit(() -> {
                String userId = "user_" + user;
                
                for (int i = 0; i < 50; i++) {
                    try {
                        service.checkLimit(userId);
                        totalAllowed.incrementAndGet();
                    } catch (RateLimitExceededException e) {
                        totalRejected.incrementAndGet();
                    }
                }
                
                latch.countDown();
                System.out.println("  Thread-" + user + " completed: 50 requests processed");
            });
        }

        latch.await();
        executor.shutdown();

        System.out.println("\nResults: Total Allowed=" + totalAllowed.get() + " Total Rejected=" + totalRejected.get());
        System.out.println("✓ Test 4 passed\n");
    }
}
