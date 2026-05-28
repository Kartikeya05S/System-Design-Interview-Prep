/**
 * Main notification service with async sending and retry logic
 * Uses thread pool for non-blocking delivery
 */

import java.util.*;
import java.util.concurrent.*;

public class NotificationService {
    private ExecutorService threadPool;
    private int poolSize;
    private int maxRetries;
    private long retryDelayMs;
    private Map<String, Notification> notificationHistory;  // Track sent notifications

    public NotificationService() {
        this(5, 3, 1000);  // Default: 5 threads, 3 retries, 1 second delay
    }

    public NotificationService(int poolSize, int maxRetries, long retryDelayMs) {
        this.poolSize = poolSize;
        this.maxRetries = maxRetries;
        this.retryDelayMs = retryDelayMs;
        this.threadPool = Executors.newFixedThreadPool(poolSize);
        this.notificationHistory = new ConcurrentHashMap<>();
    }

    /**
     * Send a notification asynchronously with automatic retry on failure
     * @param request The notification request
     * @return NotificationResponse with status and ID
     */
    public NotificationResponse sendAsync(NotificationRequest request) 
            throws InvalidNotificationException {
        
        // Validate input
        validateRequest(request);

        // Create notification entity
        Notification notification = new Notification(
            request.getRecipient(),
            request.getChannel(),
            request.getMessageBody()
        );
        notification.setMaxRetries(maxRetries);
        
        if (request.getSubject() != null) {
            notification.setSubject(request.getSubject());
        }

        // Store in history
        notificationHistory.put(notification.getNotificationId(), notification);

        // Submit to thread pool for async processing
        threadPool.submit(() -> {
            sendWithRetry(notification);
        });

        // Return immediate response
        NotificationResponse response = new NotificationResponse();
        response.setNotificationId(notification.getNotificationId());
        response.setStatus(NotificationStatus.PENDING);
        response.setSuccess(true);
        response.setMessage("Notification queued for delivery");

        return response;
    }

    /**
     * Send notification with retry logic
     */
    private void sendWithRetry(Notification notification) {
        NotificationSender sender = NotificationSenderFactory.createSender(notification.getChannel());

        while (notification.canRetry()) {
            try {
                sender.send(notification);
                notification.setStatus(NotificationStatus.SENT);
                notification.setSentAt(System.currentTimeMillis());
                System.out.println("✓ [" + notification.getChannel().getDisplayName() + "] " +
                        "Notification " + notification.getNotificationId() + " delivered successfully");
                return;  // Success
            } catch (NotificationSendingException e) {
                notification.setErrorMessage(e.getMessage());
                notification.incrementRetryCount();

                if (notification.canRetry()) {
                    notification.setStatus(NotificationStatus.RETRYING);
                    System.out.println("✗ [RETRY] Attempt " + notification.getRetryCount() + 
                            " for notification " + notification.getNotificationId() + 
                            ": " + e.getMessage());
                    
                    // Wait before retry
                    try {
                        Thread.sleep(retryDelayMs * notification.getRetryCount());  // Exponential backoff
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                } else {
                    notification.setStatus(NotificationStatus.FAILED);
                    System.out.println("✗ [FAILED] Notification " + notification.getNotificationId() + 
                            " failed after " + notification.getRetryCount() + " retries: " + e.getMessage());
                }
            }
        }
    }

    /**
     * Get the status of a previously sent notification
     */
    public NotificationStatus getStatus(String notificationId) throws InvalidNotificationException {
        Notification notification = notificationHistory.get(notificationId);
        
        if (notification == null) {
            throw new InvalidNotificationException("Notification not found: " + notificationId);
        }

        return notification.getStatus();
    }

    /**
     * Get detailed information about a notification
     */
    public Notification getNotificationDetails(String notificationId) throws InvalidNotificationException {
        Notification notification = notificationHistory.get(notificationId);
        
        if (notification == null) {
            throw new InvalidNotificationException("Notification not found: " + notificationId);
        }

        return notification;
    }

    /**
     * Get all notifications with a specific status
     */
    public List<Notification> getNotificationsByStatus(NotificationStatus status) {
        List<Notification> result = new ArrayList<>();
        
        for (Notification notification : notificationHistory.values()) {
            if (notification.getStatus() == status) {
                result.add(notification);
            }
        }
        
        return result;
    }

    /**
     * Validate notification request
     */
    private void validateRequest(NotificationRequest request) throws InvalidNotificationException {
        if (request.getRecipient() == null || request.getRecipient().isEmpty()) {
            throw new InvalidNotificationException("Recipient is required");
        }

        if (request.getChannel() == null) {
            throw new InvalidNotificationException("Notification channel is required");
        }

        if (request.getMessageBody() == null || request.getMessageBody().isEmpty()) {
            throw new InvalidNotificationException("Message body is required");
        }
    }

    /**
     * Get total number of notifications sent
     */
    public int getTotalNotificationCount() {
        return notificationHistory.size();
    }

    /**
     * Get statistics about notifications
     */
    public Map<String, Integer> getNotificationStats() {
        Map<String, Integer> stats = new HashMap<>();
        
        stats.put("Total", notificationHistory.size());
        stats.put("Sent", (int) notificationHistory.values().stream()
            .filter(n -> n.getStatus() == NotificationStatus.SENT)
            .count());
        stats.put("Failed", (int) notificationHistory.values().stream()
            .filter(n -> n.getStatus() == NotificationStatus.FAILED)
            .count());
        stats.put("Pending", (int) notificationHistory.values().stream()
            .filter(n -> n.getStatus() == NotificationStatus.PENDING)
            .count());
        stats.put("Retrying", (int) notificationHistory.values().stream()
            .filter(n -> n.getStatus() == NotificationStatus.RETRYING)
            .count());

        return stats;
    }

    /**
     * Shutdown the service gracefully
     */
    public void shutdown() {
        threadPool.shutdown();
        try {
            if (!threadPool.awaitTermination(5, TimeUnit.SECONDS)) {
                threadPool.shutdownNow();
            }
        } catch (InterruptedException e) {
            threadPool.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Wait for all pending notifications to complete
     */
    public void waitForCompletion(long timeoutMs) throws InterruptedException {
        long startTime = System.currentTimeMillis();
        
        while (System.currentTimeMillis() - startTime < timeoutMs) {
            boolean allComplete = notificationHistory.values().stream()
                .allMatch(n -> n.getStatus() == NotificationStatus.SENT || 
                             n.getStatus() == NotificationStatus.FAILED);
            
            if (allComplete) {
                return;
            }
            
            Thread.sleep(100);
        }
    }
}
