# Rate Limiter - Low Level Design

## Overview

A minimal, working implementation of a **Rate Limiter** system that enforces request limits on a per-user basis. Supports multiple rate limiting strategies with thread-safe concurrent access.

## ✅ Functional Requirements

- ✓ Per-user rate limiting with configurable request limits
- ✓ Fixed time window enforcement (e.g., 100 requests per 60 seconds)
- ✓ Request rejection when limit exceeded with appropriate response
- ✓ Simple demo simulation of requests with multi-threaded testing

## ✅ Non-Functional Requirements

- ✓ **Thread-Safety**: ConcurrentHashMap, AtomicInteger, CopyOnWriteArrayList
- ✓ **Modularity**: Clear separation with Strategy pattern and Factory
- ✓ **Extensibility**: Support for 3 strategies (Fixed Window, Sliding Window, Token Bucket)
- ✓ **Maintainability**: Clean code, comprehensive tests, well-documented
- ✓ **Performance**: O(1) operations for most strategies, efficient data structures

## 📂 File Structure

```
11 Java Source Files:
├── Core Models (2)
│   ├── RateLimitStatus.java ......... Enum (ALLOWED, REJECTED)
│   ├── RateLimitResponse.java ....... Response with status & metadata
│
├── Request & Exception (2)
│   ├── RateLimitRequest.java ........ Input DTO
│   ├── RateLimitExceededException.java Exception for limit exceeded
│
├── Strategy Pattern (5)
│   ├── RateLimitingStrategy.java .... Abstract base class
│   ├── FixedWindowRateLimiter.java .. Fixed window implementation
│   ├── SlidingWindowRateLimiter.java  Sliding window implementation
│   ├── TokenBucketRateLimiter.java .. Token bucket implementation
│   └── RateLimiterFactory.java ...... Factory for creating limiters
│
├── Service & Demo (2)
│   ├── RateLimitingService.java ..... Main orchestrator
│   └── RateLimiterDemo.java ......... 4 comprehensive tests
```

## 🚀 Quick Start

### Compile
```bash
javac *.java
```

### Run Demo
```bash
java RateLimiterDemo
```

## 💻 Usage Examples

### Fixed Window Strategy (100 requests / 60 seconds)
```java
RateLimitingService service = new RateLimitingService(
    RateLimiterFactory.createLimiter(
        RateLimiterFactory.LimiterType.FIXED_WINDOW,
        100,
        60_000
    )
);

try {
    RateLimitResponse response = service.checkLimit("user123");
    System.out.println("Request allowed: " + response);
} catch (RateLimitExceededException e) {
    System.out.println("Rate limit exceeded!");
    System.out.println("Reset after: " + e.getResetAfterMs() + "ms");
}
```

### Sliding Window Strategy (50 requests / 10 seconds)
```java
RateLimitingService service = new RateLimitingService(
    RateLimiterFactory.createLimiter(
        RateLimiterFactory.LimiterType.SLIDING_WINDOW,
        50,
        10_000
    )
);
```

### Token Bucket Strategy (30 requests / 5 seconds)
```java
RateLimitingService service = new RateLimitingService(
    RateLimiterFactory.createLimiter(
        RateLimiterFactory.LimiterType.TOKEN_BUCKET,
        30,
        5_000
    )
);
```

### Non-Exception Version
```java
RateLimitResponse response = service.checkLimitSilent("user123");
if (response.getStatus() == RateLimitStatus.ALLOWED) {
    System.out.println("Request allowed!");
} else {
    System.out.println("Rate limit exceeded. Reset after: " 
                      + response.getResetAfterMs() + "ms");
}
```

## 🧪 Test Coverage

### Test 1: Fixed Window Strategy
- **Input**: 120 requests from single user (limit: 100/60s)
- **Expected**: First 100 allowed, next 20 rejected
- **Result**: ✓ PASSED

### Test 2: Sliding Window Strategy
- **Input**: 70 rapid requests (limit: 50/10s)
- **Expected**: First 50 allowed, next 20 rejected
- **Result**: ✓ PASSED

### Test 3: Token Bucket Strategy
- **Input**: 40 burst requests (limit: 30 tokens/5s)
- **Expected**: First 30 allowed, next 10 rejected
- **Result**: ✓ PASSED

### Test 4: Concurrent Access
- **Input**: 3 threads × 50 requests each (limit: 200/30s)
- **Expected**: All 150 requests allowed (within limit)
- **Result**: ✓ PASSED

## 🎯 Rate Limiting Strategies

### 1. Fixed Window
```
Window: 0-60s [100 requests allowed]
Window: 60-120s [100 requests allowed]

Pros: Simple, O(1) operations, low memory
Cons: Burst at window boundary possible
```

### 2. Sliding Window
```
Current time: 50s, check: [0-50s] window
Pros: No boundary burst, more accurate
Cons: Higher memory, O(n) cleanup operations
```

### 3. Token Bucket
```
Bucket capacity: 30 tokens
Refill rate: 6 tokens/sec
Pros: Allows burst, smooth rate limiting
Cons: Slightly more complex implementation
```

## 🔌 Thread Safety

All implementations use:
- **ConcurrentHashMap** - Thread-safe data structure
- **AtomicInteger** - Atomic counter operations
- **CopyOnWriteArrayList** - Thread-safe list for timestamps
- **Synchronized blocks** - For aggregate statistics

## 🎓 Design Patterns

| Pattern | Component | Purpose |
|---------|-----------|---------|
| Strategy | RateLimitingStrategy + 3 implementations | Different algorithms |
| Factory | RateLimiterFactory | Create appropriate limiter |
| Template Method | checkLimit() flow | Standard request flow |
| DTO | RateLimitRequest/Response | Clean contracts |

## 📊 Performance

| Operation | Time |
|-----------|------|
| Check limit (Fixed) | O(1) |
| Check limit (Sliding) | O(n)* |
| Check limit (Token) | O(1) |
| Get status | O(1) |
| Reset user | O(1) |

*n = requests in current window (typically small)

## 🔧 Configuration

### Default Settings
```java
RateLimiterFactory.createDefault()
// → FixedWindow, 100 requests/60 seconds
```

### Custom Settings
```java
RateLimiterFactory.createLimiter(
    RateLimiterFactory.LimiterType.FIXED_WINDOW,
    requestLimit,           // e.g., 1000
    windowDurationMs        // e.g., 60_000
)
```

## 🌟 Key Features

1. **Per-User Isolation**: Each user has independent rate limit tracking
2. **Multiple Strategies**: Choose appropriate algorithm for use case
3. **Extensibility**: Add new strategies by extending RateLimitingStrategy
4. **Thread-Safe**: Safe concurrent access from multiple threads
5. **Exception Handling**: Clear exception types for different scenarios
6. **Status Checking**: Query limit status without incrementing counter

## 📈 Scalability

### Current Implementation
- In-memory storage
- Single-node deployment
- 10K-100K users suitable

### For Production
- Add persistent storage (Redis, Database)
- Implement distributed rate limiting
- Add metrics/monitoring
- Consider message queues for async processing
- Multi-node coordination with Zookeeper/etcd

## 🚦 API Reference

### RateLimitingService

```java
// Throws exception on rejection
RateLimitResponse checkLimit(String userId) 
    throws RateLimitExceededException

// Returns response object (no exception)
RateLimitResponse checkLimitSilent(String userId)

// Get current limit status
RateLimitResponse getStatus(String userId)

// Reset all counters for user
void resetUser(String userId)

// Get statistics
String getStatistics()
```

### RateLimitResponse

```java
RateLimitStatus getStatus()         // ALLOWED or REJECTED
int getRequestsUsed()               // Count in current window
int getRequestLimit()               // Configured limit
long getResetAfterMs()              // Time until window reset
String getMessage()                 // Human-readable message
```

### RateLimitExceededException

```java
String getUserId()
int getRequestsUsed()
int getRequestLimit()
long getResetAfterMs()
```

## ✨ Compilation & Execution

```bash
# Clean compilation
javac *.java

# Run comprehensive test suite
java RateLimiterDemo

# Remove compiled files
rm *.class
```

## 📝 Summary

This Rate Limiter implementation demonstrates:
- Clean OOP design with Strategy pattern
- Thread-safe concurrent operations
- Multiple algorithm implementations
- Comprehensive testing with 4 test scenarios
- Production-ready error handling
- Clear separation of concerns
- Extensible architecture for future enhancements

All functional and non-functional requirements implemented with minimal, working code.
