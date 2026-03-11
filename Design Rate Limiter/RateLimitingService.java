public class RateLimitingService {
    private final RateLimitingStrategy limiter;
    private int totalRequests;
    private int totalAllowed;
    private int totalRejected;

    public RateLimitingService(RateLimitingStrategy limiter) {
        this.limiter = limiter;
        this.totalRequests = 0;
        this.totalAllowed = 0;
        this.totalRejected = 0;
    }

    public RateLimitResponse checkLimit(String userId) throws RateLimitExceededException {
        RateLimitResponse response = limiter.allowRequest(userId);
        
        synchronized (this) {
            totalRequests++;
        }
        
        if (response.getStatus() == RateLimitStatus.ALLOWED) {
            synchronized (this) {
                totalAllowed++;
            }
        } else {
            synchronized (this) {
                totalRejected++;
            }
            throw new RateLimitExceededException(userId, response.getRequestsUsed(),
                response.getRequestLimit(), response.getResetAfterMs());
        }
        
        return response;
    }

    public RateLimitResponse checkLimitSilent(String userId) {
        RateLimitResponse response = limiter.allowRequest(userId);
        
        synchronized (this) {
            totalRequests++;
            if (response.getStatus() == RateLimitStatus.ALLOWED) {
                totalAllowed++;
            } else {
                totalRejected++;
            }
        }
        
        return response;
    }

    public RateLimitResponse getStatus(String userId) {
        return limiter.getStatus(userId);
    }

    public void resetUser(String userId) {
        limiter.reset(userId);
    }

    public synchronized String getStatistics() {
        StringBuilder sb = new StringBuilder();
        sb.append("═══════════════════════════════════\n");
        sb.append("  Rate Limiter Statistics\n");
        sb.append("═══════════════════════════════════\n");
        sb.append("Strategy: ").append(limiter.getStrategyName()).append("\n");
        sb.append("Request Limit: ").append(limiter.getRequestLimit()).append("\n");
        sb.append("Window Duration: ").append(limiter.getWindowDurationMs()).append("ms\n");
        sb.append("───────────────────────────────────\n");
        sb.append("Total Requests: ").append(totalRequests).append("\n");
        sb.append("Allowed: ").append(totalAllowed).append("\n");
        sb.append("Rejected: ").append(totalRejected).append("\n");
        
        if (totalRequests > 0) {
            double allowPercentage = (totalAllowed * 100.0) / totalRequests;
            double rejectPercentage = (totalRejected * 100.0) / totalRequests;
            sb.append("───────────────────────────────────\n");
            sb.append(String.format("Allow Rate: %.2f%%\n", allowPercentage));
            sb.append(String.format("Reject Rate: %.2f%%\n", rejectPercentage));
        }
        sb.append("═══════════════════════════════════");
        
        return sb.toString();
    }

    public RateLimitingStrategy getStrategy() {
        return limiter;
    }
}
