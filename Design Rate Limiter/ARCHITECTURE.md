# Rate Limiter - Architecture & Design

## System Architecture

```
┌─────────────────────────────────────────────────────────────┐
│                    Client Application                        │
└──────────────────────┬──────────────────────────────────────┘
                       │
                       ↓
┌─────────────────────────────────────────────────────────────┐
│              RateLimitingService (Orchestrator)             │
│  ┌───────────────────────────────────────────────────────┐  │
│  │  • checkLimit(userId) → throws exception             │  │
│  │  • checkLimitSilent(userId) → returns response       │  │
│  │  • getStatus(userId)                                 │  │
│  │  • resetUser(userId)                                 │  │
│  │  • getStatistics()                                   │  │
│  └───────────────────────────────────────────────────────┘  │
│                       │                                      │
│         ┌─────────────┴─────────────┐                       │
│         │ Delegates to Strategy     │                       │
│         ↓                           ↓                       │
└─────────────────────────────────────────────────────────────┘
          │                          │
          ↓                          ↓
    ┌──────────────────┐    ┌──────────────────┐
    │ RateLimitingStrateg│  │  RateLimiterFacty
    │   (Abstract)      │  │  (Creates Strategy)
    └──────────────────┘  └──────────────────┘
          │
     ┌────┼────┐
     ↓    ↓    ↓
  Fixed Sliding Token
  Window Window Bucket
```

## Component Details

### 1. RateLimitingService (Orchestrator)
- Entry point for all rate limiting operations
- Maintains aggregate statistics
- Delegates to strategy implementation
- Thread-safe with synchronized blocks

**Key Methods:**
- `checkLimit(userId)`: Throws exception on rejection
- `checkLimitSilent(userId)`: Returns response object
- `getStatus(userId)`: Query without modifying state
- `getStatistics()`: Aggregate performance metrics

### 2. RateLimitingStrategy (Abstract Base)
- Defines contract for all rate limiters
- Provides common interface
- Subclasses implement specific algorithms

**Abstract Methods:**
- `allowRequest(userId)`: Core rate limit check
- `getStatus(userId)`: Query current state
- `reset(userId)`: Clear user's counters

### 3. FixedWindowRateLimiter
```
Algorithm:
- Divide time into fixed windows [0-60s], [60-120s], etc.
- Each window allows fixed number of requests
- When window expires, counter resets to 0

Data Structures:
- userWindowStartMap: ConcurrentHashMap<String, Long>
  └─ Maps userId → window start time
- userRequestCountMap: ConcurrentHashMap<String, AtomicInteger>
  └─ Maps userId → request count in current window

Time Complexity: O(1)
Space Complexity: O(n) where n = number of users
```

### 4. SlidingWindowRateLimiter
```
Algorithm:
- Maintain list of request timestamps for each user
- Check: count requests in [now - window, now]
- Remove old timestamps outside window
- Allow if count < limit

Data Structures:
- userRequestTimestamps: ConcurrentHashMap<String, CopyOnWriteArrayList<Long>>
  └─ Maps userId → list of request timestamps

Time Complexity: O(n)* where n = requests in window
Space Complexity: O(m*n) where m = users, n = avg requests/window
*Typically small, as n is bounded by request limit
```

### 5. TokenBucketRateLimiter
```
Algorithm:
- Each user has bucket with tokens (capacity = limit)
- Tokens added at fixed rate (limit/windowDuration)
- Each request consumes 1 token
- Request allowed if tokens > 0

Data Structures:
- userTokenMap: ConcurrentHashMap<String, AtomicInteger>
  └─ Maps userId → available tokens
- userLastRefillMap: ConcurrentHashMap<String, Long>
  └─ Maps userId → last refill timestamp

Time Complexity: O(1)
Space Complexity: O(n) where n = number of users
```

### 6. RateLimiterFactory (Factory Pattern)
```
Supports three strategies:
- FIXED_WINDOW (default): Simple, low overhead
- SLIDING_WINDOW: More accurate, higher overhead
- TOKEN_BUCKET: Allows burst traffic

Usage:
RateLimiterFactory.createLimiter(
    LimiterType.FIXED_WINDOW,
    100,      // requestLimit
    60_000    // windowDurationMs
)
```

## Data Flow Diagrams

### Request Flow (Fixed Window)
```
User Request
    │
    ↓
RateLimitingService.checkLimit(userId)
    │
    ├─→ Get window start time for user
    ├─→ Check if window expired
    │   └─→ If expired: reset window & counter
    ├─→ Increment request counter
    ├─→ Check: counter <= limit?
    │   ├─→ YES: return ALLOWED response
    │   └─→ NO: return REJECTED response + throw exception
    │
    ↓
Client receives response/exception
```

### Request Flow (Sliding Window)
```
User Request
    │
    ↓
RateLimitingService.checkLimitSilent(userId)
    │
    ├─→ Get request timestamps list for user
    ├─→ Remove timestamps outside window [now-duration, now]
    ├─→ Count remaining requests in window
    ├─→ Check: count < limit?
    │   ├─→ YES: add current timestamp, return ALLOWED
    │   └─→ NO: return REJECTED (no new timestamp added)
    │
    ↓
Client receives response
```

### Request Flow (Token Bucket)
```
User Request
    │
    ↓
RateLimitingService.checkLimitSilent(userId)
    │
    ├─→ Calculate elapsed time since last refill
    ├─→ Calculate tokens to add: elapsed * refillRate
    ├─→ Add tokens (cap at bucket capacity)
    ├─→ Check: tokens > 0?
    │   ├─→ YES: consume 1 token, return ALLOWED
    │   └─→ NO: return REJECTED
    │
    ↓
Client receives response
```

## Thread Safety Analysis

### Shared Data Structures
```
ConcurrentHashMap
├─ Thread-safe by default
├─ Uses internal locking (segment-based)
└─ Safe for concurrent reads/writes

AtomicInteger
├─ Atomic increment/decrement operations
├─ No external synchronization needed
└─ O(1) performance

CopyOnWriteArrayList
├─ Thread-safe
├─ Copy-on-write semantics
├─ Safe for concurrent iteration
└─ Good for read-heavy workloads
```

### Synchronization Strategy
```
Service Level: Synchronized blocks for statistics aggregation
└─ totalRequests++
└─ totalAllowed++
└─ totalRejected++

Strategy Level: No additional synchronization
└─ All data structures are inherently thread-safe
└─ Atomic operations used where needed
```

## Concurrency Guarantees

1. **Per-User Request Isolation**
   - Each user's requests independent
   - No cross-user blocking

2. **Atomic Operations**
   - Counter increments atomic
   - Window resets atomic
   - No partial state updates

3. **Visibility Guarantees**
   - ConcurrentHashMap provides visibility
   - All writes visible to subsequent reads
   - Memory barriers handled internally

## Time Complexity Analysis

| Operation | Fixed | Sliding | Token |
|-----------|-------|---------|-------|
| allowRequest | O(1) | O(n)* | O(1) |
| getStatus | O(1) | O(n)* | O(1) |
| reset | O(1) | O(1) | O(1) |

*n = requests in current window (bounded by limit)

## Space Complexity Analysis

| Strategy | Per-User Space |
|----------|---|
| Fixed Window | O(1) - only stores timestamp + counter |
| Sliding Window | O(n)* - stores list of timestamps |
| Token Bucket | O(1) - only stores token count + timestamp |

*n = request limit

## Key Design Decisions

### 1. Strategy Pattern
**Why?** Different algorithms have different tradeoffs
- Fixed Window: Simple, fast, but burst at boundary
- Sliding Window: Accurate, but higher overhead
- Token Bucket: Smooth, allows burst

### 2. Factory Pattern
**Why?** Centralize object creation, easy to add strategies
- Single point for new algorithm support
- Factory handles configuration
- Decouples client from concrete classes

### 3. Exception vs Silent Modes
**Why?** Flexibility for different use cases
- `checkLimit()`: Throws exception (traditional)
- `checkLimitSilent()`: Returns response (modern)

### 4. Concurrent Collections
**Why?** Avoid explicit synchronization overhead
- ConcurrentHashMap: Lock-free reads
- AtomicInteger: Atomic operations
- CopyOnWriteArrayList: Iteration safety

### 5. Per-User Isolation
**Why?** Each user independent, no global bottleneck
- Scales to thousands of users
- No cross-user contention
- Fair rate limiting

## Error Handling

```
Exception Hierarchy:
└─ RateLimitExceededException extends Exception
   ├─ userId: String
   ├─ requestsUsed: int
   ├─ requestLimit: int
   └─ resetAfterMs: long
```

## Extensibility

### Adding New Strategy
```java
1. Create class extending RateLimitingStrategy:
   public class MyRateLimiter extends RateLimitingStrategy { }

2. Implement required methods:
   - allowRequest(userId)
   - getStatus(userId)
   - reset(userId)

3. Add to factory:
   case MY_LIMITER:
       return new MyRateLimiter(requestLimit, windowDurationMs);

4. Add enum type:
   public enum LimiterType {
       ..., MY_LIMITER
   }
```

## Performance Optimization Tips

1. **Choose Right Strategy**
   - Fixed: High throughput, some burst possible
   - Sliding: Accurate, moderate throughput
   - Token: Allows burst, smooth rate

2. **Tune Window Duration**
   - Shorter: More responsive, more memory
   - Longer: Less responsive, less memory

3. **Monitor Statistics**
   - Track allow/reject rates
   - Identify bottlenecks
   - Adjust limits as needed

4. **Consider Distributed**
   - For production: use Redis or Zookeeper
   - Share rate limit state across servers
   - Coordinate via centralized store

## Testing Strategy

```
Unit Tests:
├─ Per-user isolation
├─ Window boundary conditions
├─ Exception handling
└─ Status queries

Integration Tests:
├─ Multi-user scenarios
├─ Thread safety
├─ Concurrent access
└─ All three strategies
```

## Diagram: Fixed Window Timeline

```
Time:  0         60        120       180
       |---------|---------|---------|
       │ Window 1│ Window 2│ Window 3│
       │ 100 req │ 100 req │ 100 req │
       
Request #1-100:   ALLOWED  (in Window 1)
Request #101-120: REJECTED (Window 1 full)
```

## Diagram: Token Bucket Refill

```
Time: 0s              5s               10s
      │               │                │
      ↓               ↓                ↓
Tokens: 30    →    15-30    →    0-30
        ├─ Rate: 6 tokens/sec
        ├─ Capacity: 30
        └─ Each request: -1 token
```

## Summary

The Rate Limiter uses Strategy and Factory patterns to provide flexible, thread-safe rate limiting. Three implementations cover different use cases:
- **Fixed Window**: Simple, fast
- **Sliding Window**: Accurate
- **Token Bucket**: Smooth, burst-friendly

All implementations are O(1) or O(n) with n bounded by request limit, providing excellent performance for production systems.
