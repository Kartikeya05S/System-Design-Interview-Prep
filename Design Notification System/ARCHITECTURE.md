# Notification System - Architecture & Design

## System Architecture

### High-Level Flow

```
┌─────────────────────────────────────────────────────────────────────┐
│                         Client Application                          │
└────────────────┬────────────────────────────────────────────────────┘
                 │
                 │ NotificationRequest
                 │
┌────────────────▼────────────────────────────────────────────────────┐
│                    NotificationService                              │
│                  (Main Orchestrator)                                │
├─────────────────────────────────────────────────────────────────────┤
│ 1. Validate Request                                                 │
│ 2. Create Notification entity                                       │
│ 3. Store in history                                                 │
│ 4. Submit to thread pool                                            │
└────┬────────────────────────────────────────────────────────────────┘
     │
     ├─ Thread Pool (ExecutorService)
     │  ├─ sendWithRetry(notification)
     │  │  ├─ Get sender via Factory
     │  │  ├─ Try to send
     │  │  ├─ On failure: retry with backoff
     │  │  └─ Update status
     │  │
     │  └─ Repeat for each notification
     │
     └─ Return NotificationResponse immediately
        (Async - doesn't wait for sending)
```

### Request/Response Flow

```
┌──────────────────────────────────────┐
│   NotificationRequest Input          │
├──────────────────────────────────────┤
│ - recipient (email/phone/device)     │
│ - channel (EMAIL/SMS/PUSH)           │
│ - subject (optional)                 │
│ - messageBody (mandatory)            │
└────────────┬─────────────────────────┘
             │
             ▼
┌──────────────────────────────────────┐
│    Validation & Entity Creation      │
├──────────────────────────────────────┤
│ - Validate request fields            │
│ - Create Notification object         │
│ - Generate unique ID                 │
│ - Set status = PENDING               │
└────────────┬─────────────────────────┘
             │
             ▼
┌──────────────────────────────────────┐
│   NotificationResponse Output        │
├──────────────────────────────────────┤
│ - notificationId                     │
│ - status = PENDING                   │
│ - success = true                     │
│ - message = "queued for delivery"    │
└──────────────────────────────────────┘

(Client gets response immediately)

(Async execution happens in background)
     │
     ▼
┌──────────────────────────────────────┐
│     Async Sending (Thread Pool)      │
├──────────────────────────────────────┤
│ Notification status updates:         │
│ PENDING → RETRYING → SENT/FAILED     │
└──────────────────────────────────────┘
```

## Notification Lifecycle

```
START
  │
  ├─ Create NotificationRequest
  │
  ├─ Validate request
  │   ├─ recipient not empty
  │   ├─ channel not null
  │   ├─ messageBody not empty
  │   └─ (channel-specific validation)
  │
  ├─ Create Notification entity
  │   ├─ Generate ID
  │   ├─ Set status = PENDING
  │   └─ Set retryCount = 0
  │
  ├─ Store in history (ConcurrentHashMap)
  │
  ├─ Submit to thread pool
  │
  ├─ Return NotificationResponse
  │   └─ (immediately, without waiting)
  │
  └─ Background thread: sendWithRetry()
      │
      ├─ Loop: while canRetry()
      │
      ├─ Get sender via Factory
      │   ├─ Email → EmailNotificationSender
      │   ├─ SMS → SMSNotificationSender
      │   └─ Push → PushNotificationSender
      │
      ├─ Call sender.send(notification)
      │   ├─ Validate notification
      │   ├─ Execute sending logic
      │   └─ Update status to SENT
      │
      ├─ On Success:
      │   ├─ status = SENT
      │   ├─ sentAt = current time
      │   └─ Return
      │
      ├─ On Failure:
      │   ├─ status = RETRYING
      │   ├─ incrementRetryCount()
      │   ├─ if canRetry():
      │   │   └─ Sleep(delay * retryCount)
      │   └─ else:
      │       └─ status = FAILED
      │
      └─ END
```

## Component Architecture

### Storage Strategy

```
NotificationService
│
└─ notificationHistory: ConcurrentHashMap<String, Notification>
   │
   ├─ Thread-safe without external locking
   ├─ Key: notification ID (String)
   └─ Value: Notification object
   
   Benefits:
   ├─ O(1) average lookup
   ├─ Safe for concurrent access
   └─ No synchronization overhead
```

### Thread Pool Strategy

```
ExecutorService (FixedThreadPool)
│
├─ Size: Configurable (default 5)
├─ Tasks: sendWithRetry() tasks
├─ Behavior: Non-blocking queue
└─ Thread lifecycle: Managed by executor

Flow:
1. New notification queued
2. Available thread picks it up
3. Thread executes sendWithRetry()
4. On failure: retry in same thread
5. On success/max retries: thread released
6. Next task picked from queue
```

### Sender Factory

```
NotificationSenderFactory
│
├─ Method: createSender(NotificationChannel)
│
└─ Switch statement:
   ├─ EMAIL → new EmailNotificationSender()
   ├─ SMS → new SMSNotificationSender()
   ├─ PUSH → new PushNotificationSender()
   └─ default → IllegalArgumentException

Benefits:
├─ Centralized sender creation
├─ Easy to add new channels
├─ Single responsibility
└─ Follows Factory pattern
```

## Validation Flow

### Email Validation

```
Input: "user@example.com"
│
├─ Check not empty ✓
├─ Check contains @ ✓
├─ Check regex match ✓
│  Pattern: ^[A-Za-z0-9+_.-]+@(.+)$
│
└─ Valid → Send
```

### SMS Validation

```
Input: "9876543210"
│
├─ Check not empty ✓
├─ Check length = 10 ✓
├─ Check all digits ✓
├─ Check message ≤ 160 chars ✓
│
└─ Valid → Send
```

### Push Validation

```
Input: "550e8400-e29b-41d4-a716-446655440000"
│
├─ Check not empty ✓
├─ Check format (UUID or hex) ✓
│  Pattern: ^[a-f0-9-]{36}$ (UUID)
│           OR
│           ^[a-f0-9]{64}$ (hex)
│
└─ Valid → Send
```

## Retry Strategy

### Exponential Backoff

```
Attempt 1: Send immediately
  │
  ├─ Fail → Error message: "Service unavailable"
  └─ Success → SENT

Attempt 2: Wait 500ms (delay * 1)
  │
  ├─ Fail → Error message: "Service unavailable"
  └─ Success → SENT

Attempt 3: Wait 1000ms (delay * 2)
  │
  ├─ Fail → Error message: "Service unavailable"
  └─ Success → SENT

Attempt 4: Wait 1500ms (delay * 3)
  │
  ├─ Fail → FAILED (max retries reached)
  │   └─ Final error message: "Failed after 3 retries"
  └─ Success → SENT
```

### Configuration

```
NotificationService service = new NotificationService(
    5,      // Thread pool size
    3,      // Max retries
    1000    // Initial delay in milliseconds
);

Total max wait time = sum of (delay * i) for i = 1 to maxRetries
                    = delay * (1 + 2 + 3 + ... + maxRetries)
                    = delay * (maxRetries * (maxRetries + 1) / 2)
                    = 1000 * (3 * 4 / 2)
                    = 1000 * 6 = 6000 ms = 6 seconds per notification
```

## Failure Scenarios & Handling

### Scenario 1: Invalid Email

```
Input: "invalid-email"
│
├─ Validation: Regex doesn't match
├─ Exception: InvalidNotificationException
├─ No retries: Validation failure is permanent
└─ Status: FAILED
   └─ Error: "Email validation failed: Invalid email address"
```

### Scenario 2: Network Failure (Transient)

```
Attempt 1: Service unavailable
  └─ Exception: NotificationSendingException

Attempt 2: Wait 500ms → Service available → SUCCESS
  └─ Status: SENT
```

### Scenario 3: Phone Number Too Short

```
Input: "123"
│
├─ Validation: Length < 10
├─ Exception: InvalidNotificationException
├─ No retries: Validation failure is permanent
└─ Status: FAILED
```

### Scenario 4: SMS Too Long

```
Input: "Message..." (200 chars)
│
├─ Validation: Length > 160
├─ Exception: InvalidNotificationException
├─ No retries: Can't be shortened automatically
└─ Status: FAILED
```

## Performance Analysis

### Time Complexity

```
Operation               | Complexity | Details
────────────────────────┼────────────┼──────────────────────
sendAsync()             | O(1)       | Queue operation only
Validation              | O(1)       | Regex matching
Notification creation   | O(1)       | Simple object creation
Store in history        | O(1)       | HashMap put
Get status              | O(1)       | HashMap get
Get by status           | O(n)       | Iterate all notifications
Get stats               | O(n)       | Count by status
Actual sending (async)  | O(n)       | n = max retries
```

### Space Complexity

```
Per Notification:
├─ String notificationId: ~30 bytes
├─ String recipient: ~50 bytes
├─ NotificationChannel: 4 bytes (enum)
├─ String messageBody: varies (~200 bytes avg)
├─ NotificationStatus: 4 bytes
├─ Primitives (timestamps, counts): ~80 bytes
└─ Total: ~400-500 bytes

Collection:
├─ 1,000 notifications: ~500 KB
├─ 10,000 notifications: ~5 MB
├─ 100,000 notifications: ~50 MB
└─ 1,000,000 notifications: ~500 MB (+ thread overhead)
```

### Throughput

```
With 5 threads:
├─ Send latency: <1ms (queuing)
├─ Actual send: 50-100ms + retries
├─ Theoretical throughput: 5 * 10 = 50 notifications/second
├─ With retries: 30-40 notifications/second (practical)
└─ Bottleneck: External service latency, not local code
```

## Database Schema (For Persistence)

```sql
CREATE TABLE notifications (
    notification_id VARCHAR(50) PRIMARY KEY,
    recipient VARCHAR(255) NOT NULL,
    channel VARCHAR(20) NOT NULL,  -- EMAIL, SMS, PUSH
    subject VARCHAR(500),
    message_body VARCHAR(5000) NOT NULL,
    status VARCHAR(20) NOT NULL,   -- PENDING, SENT, FAILED, RETRYING
    retry_count INT DEFAULT 0,
    max_retries INT DEFAULT 3,
    error_message VARCHAR(500),
    created_at BIGINT NOT NULL,
    sent_at BIGINT,
    
    INDEX idx_status (status),
    INDEX idx_channel (channel),
    INDEX idx_created (created_at),
    INDEX idx_recipient (recipient)
);

CREATE TABLE notification_attempts (
    attempt_id BIGINT PRIMARY KEY AUTO_INCREMENT,
    notification_id VARCHAR(50) NOT NULL,
    attempt_number INT NOT NULL,
    status VARCHAR(20) NOT NULL,
    error_message VARCHAR(500),
    attempted_at BIGINT NOT NULL,
    
    FOREIGN KEY (notification_id) REFERENCES notifications(notification_id),
    INDEX idx_notif_id (notification_id),
    INDEX idx_time (attempted_at)
);
```

## Metrics & Monitoring

```
Key Metrics:
├─ Total notifications sent
├─ Success rate (%)
├─ Failure rate (%)
├─ Average retry attempts
├─ By channel:
│  ├─ Email: success rate, avg delivery time
│  ├─ SMS: success rate, avg delivery time
│  └─ Push: success rate, avg delivery time
├─ Thread pool:
│  ├─ Queue size
│  ├─ Active threads
│  └─ Completed tasks
└─ System:
   ├─ Memory usage
   ├─ CPU usage
   └─ Response time (p50, p95, p99)
```

## Concurrency Considerations

```
Thread Safety Guarantees:
├─ ConcurrentHashMap: Thread-safe without locks
├─ Notification object: Not shared (each thread gets copy)
├─ NotificationStatus: Enum (immutable)
└─ Atomic operations: incrementRetryCount() via volatile

No Deadlocks:
├─ No object locks
├─ ExecutorService handles thread coordination
├─ No circular dependencies
└─ No blocking on shared resources

Data Consistency:
├─ Each notification processed by one thread
├─ Status updates are atomic
├─ History map is thread-safe
└─ No race conditions on notification fields
```

## Scaling Strategies

### Vertical Scaling
```
Increase thread pool size:
NotificationService service = new NotificationService(20, 3, 1000);
├─ More concurrent notifications
├─ Higher throughput
└─ Requires more CPU/memory

Optimal size: 2-3x CPU cores for I/O bound tasks
```

### Horizontal Scaling
```
Multiple service instances:
├─ Instance 1: handles emails
├─ Instance 2: handles SMS
├─ Instance 3: handles push
└─ Shared database for status
```

### Database Optimization
```
├─ Add indexes on status, channel, created_at
├─ Use connection pooling
├─ Implement write-through cache (Redis)
├─ Archive old notifications
└─ Use partitioning by date
```

## Summary

This architecture provides:
- ✅ Clean separation of concerns
- ✅ Extensible for new channels
- ✅ Non-blocking async execution
- ✅ Robust retry mechanism
- ✅ Thread-safe operations
- ✅ O(1) core operations
- ✅ Easy to monitor and maintain
- ✅ Scalable to production levels
