# URL Shortener - Architecture & Design Document

## System Architecture

### High-Level Overview
```
┌──────────────────────────────────────────────────────────────────┐
│                     Client Application                           │
└──────────────┬───────────────────────────────────────────────────┘
               │
               │ HTTP Request
               │
┌──────────────▼───────────────────────────────────────────────────┐
│                    URLShorteningService                          │
│            (Main Business Logic Orchestrator)                    │
└──┬────────────┬──────────────────┬────────────────────────────┬──┘
   │            │                  │                            │
   │            │                  │                            │
┌──▼──┐    ┌───▼────┐    ┌────────▼──────┐    ┌──────────┐    │
│Input│    │Process │    │ Validate &    │    │ Generate │    │
│Valid│    │ Request│    │ Normalize     │    │ ShortCode│    │
└──┬──┘    └───┬────┘    └────────┬──────┘    └──────────┘    │
   │            │                  │                            │
   └────────────┼──────────────────┴────────────────────────────┘
                │
                │ Store/Retrieve
                │
       ┌────────▼──────────┐
       │   URLStorage      │
       │  (Data Access)    │
       ├───────────────────┤
       │ • shortCodeMap    │
       │ • aliasMap        │
       │ • originalURLMap  │
       └─────────┬─────────┘
                 │
         ┌───────▼────────┐
         │ In-Memory or   │
         │   Database     │
         └────────────────┘
```

## Data Model

### ShortenedURL Entity
```
┌─────────────────────────────────────────┐
│         ShortenedURL                    │
├─────────────────────────────────────────┤
│ - shortCode: String (PK)                │
│ - originalURL: String                   │
│ - customAlias: String (nullable, UNIQUE)│
│ - createdAt: long                       │
│ - expirationTime: Long (nullable)       │
│ - visitCount: long                      │
│ - isActive: boolean                     │
├─────────────────────────────────────────┤
│ Methods:                                │
│ + hasExpired(): boolean                 │
│ + isAccessible(): boolean               │
│ + incrementVisitCount(): void           │
└─────────────────────────────────────────┘
```

## Flow Diagrams

### 1. URL Shortening Flow
```
START
  │
  ├─► Validate URL format
  │     ├─ Valid ────┐
  │     └─ Invalid ──┼─► Return Error
  │
  ├─► Normalize URL (add protocol if needed)
  │
  ├─► Check if already shortened
  │     ├─ Yes ──────┼─► Throw URLAlreadyShortened
  │     └─ No ───┐
  │
  ├─► Has custom alias?
  │     ├─ Yes ──┬─► Validate alias format
  │     │        │     ├─ Valid ────┬─► Check alias exists
  │     │        │     │             ├─ Yes ──► Throw AliasAlreadyTakenException
  │     │        │     │             └─ No ────┐
  │     │        │     └─ Invalid ───────────┼─► Return Error
  │     │        │
  │     │        └─► Use alias as shortCode
  │     │
  │     └─ No ──┬─► Generate unique shortCode
  │             └─► (loop until unique)
  │
  ├─► Create ShortenedURL object
  │
  ├─► Set expiration if provided
  │
  ├─► Store in URLStorage
  │     ├─ shortCodeMap
  │     ├─ aliasMap
  │     └─ originalURLMap
  │
  └─► Return ShortenURLResponse
        (shortCode, shortURL, success, etc.)
  END
```

### 2. URL Redirection Flow
```
START (redirect by shortCode)
  │
  ├─► Look up shortCode in shortCodeMap
  │     ├─ Not found ──────────────┼─► Throw URLNotFoundException
  │     └─ Found ──────┐
  │
  ├─► Check if URL is accessible
  │     ├─ isActive = false ──────┼─► Throw URLNotFoundException
  │     ├─ hasExpired = true ─────┼─► Throw URLNotFoundException
  │     └─ isActive & not expired ┐
  │
  ├─► Increment visitCount
  │
  ├─► Create RedirectResponse
  │     ├─ originalURL
  │     ├─ visitCount
  │     └─ found = true
  │
  └─► Return RedirectResponse
  END
```

### 3. Short Code Generation Flow
```
START
  │
  ├─► Get current timestamp (milliseconds)
  │
  ├─► Get next value from incrementing counter
  │
  ├─► Combine: (timestamp << 20) | (counter & 0xFFFFF)
  │
  ├─► Encode to base62
  │     Sample conversions:
  │     1000 → "Q8"
  │     62000 → "4oQ"
  │     Combined long → "abc123XYZ"
  │
  ├─► Check if already exists
  │     ├─ Yes ──────────────┼─► Generate again
  │     └─ No ───────┐
  │
  └─► Return shortCode
  END
```

## Storage Strategy (ConcurrentHashMap)

### Three-Map Architecture
```
┌─────────────────────────────────────────────────────────────┐
│                  URLStorage Instance                        │
├─────────────────────────────────────────────────────────────┤
│                                                             │
│  Map 1: shortCodeMap                                       │
│  ┌───────────────────────────────────────────────────────┐ │
│  │ Key: "abc123"     → Value: ShortenedURL object       │ │
│  │ Key: "github-d"   → Value: ShortenedURL object       │ │
│  │ Key: "rickroll"   → Value: ShortenedURL object       │ │
│  │ O(1) lookup by short code                            │ │
│  └───────────────────────────────────────────────────────┘ │
│                                                             │
│  Map 2: aliasMap                                           │
│  ┌───────────────────────────────────────────────────────┐ │
│  │ Key: "github-d"   → Value: ShortenedURL object       │ │
│  │ Key: "rickroll"   → Value: ShortenedURL object       │ │
│  │ O(1) lookup by custom alias                          │ │
│  └───────────────────────────────────────────────────────┘ │
│                                                             │
│  Map 3: originalURLMap                                     │
│  ┌───────────────────────────────────────────────────────┐ │
│  │ Key: "https://www.github.com/..." →                 │ │
│  │       [ShortenedURL, ShortenedURL, ...]              │ │
│  │ Key: "https://www.youtube.com/..." →                │ │
│  │       [ShortenedURL, ...]                            │ │
│  │ Track all shortened variants of original URL         │ │
│  └───────────────────────────────────────────────────────┘ │
│                                                             │
└─────────────────────────────────────────────────────────────┘
```

## Concurrency & Thread Safety

### Thread-Safe Operations
```
URLStorage uses ConcurrentHashMap for all three maps:
├─ Thread-safe without external synchronization
├─ Supports multiple concurrent readers
├─ Supports multiple concurrent writers
└─ Minimal contention through segment-based locking

ShortCodeGenerator uses synchronized counter:
├─ Synchronized static method for generation
├─ Guarantees no duplicate short codes
└─ Minimal performance impact (generation is fast)
```

## Base62 Encoding Example

```
Input:  Long value = 123456789
Convert to base62:

123456789 % 62 = 47 → 'l'  (char at index 47)
123456789 / 62 = 1991885

1991885 % 62 = 5 → '5'
1991885 / 62 = 32127

32127 % 62 = 9 → '9'
32127 / 62 = 518

518 % 62 = 26 → 'Q'
518 / 62 = 8

8 % 62 = 8 → '8'
8 / 62 = 0

Result: Reversed = "8Q95l"
So 123456789 in base62 = "8Q95l"

This gives us 6-8 character codes that are:
✓ Shorter than decimal (10+ chars)
✓ URL-safe (no special characters)
✓ Human-readable and typeable
```

## Uniqueness Guarantee

### Counter-Based Approach
```
    Timestamp           Counter
    (ms since epoch)    (incrementing)
    ├─ Current: 1737619140000
    └─ Time changes slowly
    
    Counter: 1000, 1001, 1002, 1003, ...
    └─ Increments quickly

Combined:
short_value = (timestamp << 20) | (counter & 0xFFFFF)

Example:
Timestamp: 1737619140000
Counter: 1000-5000 (within same millisecond)

Result: 5000+ unique short codes per millisecond
Collision probability: Nearly ZERO (unless counter wraps)
```

## Error Handling Strategy

```
┌──────────────────────────────────────────────┐
│        Exception Hierarchy                   │
├──────────────────────────────────────────────┤
│                                              │
│  URLAlreadyShortened                        │
│  └─ URL appears to be shortened already    │
│                                              │
│  AliasAlreadyTakenException                 │
│  └─ Custom alias is already in use          │
│                                              │
│  URLNotFoundException                        │
│  └─ Short URL doesn't exist OR              │
│     URL has expired OR                      │
│     URL is no longer active                 │
│                                              │
└──────────────────────────────────────────────┘

Validation Errors (returned in response):
├─ Invalid URL format
├─ Invalid alias format
├─ Alias too long (>20 chars)
└─ Special characters in alias
```

## Performance Characteristics

### Time Complexity
```
Operation               | Best  | Average | Worst
───────────────────────┼───────┼─────────┼──────
Generate short code    | O(1)  | O(1)    | O(log n)*
Store URL              | O(1)  | O(1)    | O(1)
Redirect by code       | O(1)  | O(1)    | O(1)
Redirect by alias      | O(1)  | O(1)    | O(1)
Get statistics         | O(1)  | O(1)    | O(1)
Find by original URL   | O(1)  | O(1)    | O(1)
Cleanup expired URLs   | O(1)  | O(n)    | O(n)
───────────────────────┼───────┼─────────┼──────

* O(log n) only if counter needs wrapping (rare)
n = total number of shortened URLs in system
```

### Space Complexity
```
Data Structure          | Space
───────────────────────┼────────────
ShortenedURL object     | ~200-300 bytes
shortCodeMap entry      | Key: 10 bytes + Value: 200-300
aliasMap entry          | Key: 10 bytes + Value: 200-300
originalURLMap entry    | Key: 50+ bytes + Value: ArrayList

Total per URL:
~600-800 bytes for 3 map entries + object

1 million URLs ≈ 600MB - 800MB RAM
```

## Scalability Considerations

### Current Limitations
```
✗ Single-server, in-memory only
✗ No persistence after restart
✗ No distributed replication
✗ No rate limiting
✗ No user-level quotas
```

### Scaling Strategies
```
To support millions of URLs:

1. Database Persistence
   ├─ Use primary/secondary index on shortCode & customAlias
   ├─ Async write-through caching with Redis
   └─ Read from cache, write to DB

2. Distributed System
   ├─ Use consistent hashing for short code generation
   ├─ Multiple service instances with shared DB
   └─ Use Redis for distributed cache

3. Horizontal Scaling
   ├─ Load balancer frontend
   ├─ Multiple URLShorteningService instances
   └─ Shared storage backend

4. Read Optimization
   ├─ CDN for frequently accessed URLs
   ├─ Geographic distribution
   └─ Caching at edge nodes
```

## Extensibility Hooks

### 1. Storage Implementation
```java
public interface IURLStorage {
    void store(ShortenedURL url);
    ShortenedURL getByShortCode(String code);
    ShortenedURL getByAlias(String alias);
    boolean aliasExists(String alias);
    void remove(String shortCode);
    // ...
}

// Current implementation: URLStorage (ConcurrentHashMap)
// Future implementations:
// - DatabaseURLStorage (MySQL/PostgreSQL)
// - RedisURLStorage (Redis cache)
// - HybridURLStorage (DB + Cache)
```

### 2. Short Code Generation Strategy
```java
public interface IShortCodeGenerator {
    String generateShortCode();
    boolean isValidAlias(String alias);
}

// Current: Sequential counter + base62
// Alternatives:
// - RandomAlphanumeric
// - HashBased
// - CustomFormatGenerator
```

### 3. URL Validation Strategy
```java
public interface IURLValidator {
    boolean isValid(String url);
    String normalize(String url);
}

// Current: Regex-based
// Future: More sophisticated validation
```

## Testing Coverage

The demo includes 14 test scenarios:

```
✓ Test 1: Simple URL Shortening
✓ Test 2: URL Shortening with Custom Alias  
✓ Test 3: URL Shortening with Expiration
✓ Test 4: URL with Custom Alias and Expiration
✓ Test 5: Redirect Using Short Code
✓ Test 6: Redirect Using Custom Alias
✓ Test 7: Duplicate Alias Handling (Exception)
✓ Test 8: Invalid Alias Format (Validation)
✓ Test 9: Invalid URL Format (Validation)
✓ Test 10: URL Statistics
✓ Test 11: URL Not Found Handling (Exception)
✓ Test 12: System Statistics
✓ Test 13: URL Deactivation
✓ Test 14: Cleanup Expired URLs
```

## Database Schema (If Using Relational DB)

```sql
CREATE TABLE shortened_urls (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    short_code VARCHAR(20) UNIQUE NOT NULL,
    original_url VARCHAR(2048) NOT NULL,
    custom_alias VARCHAR(20) UNIQUE NULL,
    created_at BIGINT NOT NULL,
    expiration_time BIGINT NULL,
    visit_count BIGINT DEFAULT 0,
    is_active BOOLEAN DEFAULT true,
    
    INDEX idx_short_code (short_code),
    INDEX idx_custom_alias (custom_alias),
    INDEX idx_original_url (original_url),
    INDEX idx_expiration (expiration_time),
    INDEX idx_active (is_active)
);

-- For analytics
CREATE TABLE url_visits (
    id BIGINT PRIMARY KEY AUTO_INCREMENT,
    shortened_url_id BIGINT NOT NULL,
    visited_at BIGINT NOT NULL,
    referrer VARCHAR(2048),
    user_agent VARCHAR(512),
    ip_address VARCHAR(45),
    
    FOREIGN KEY (shortened_url_id) REFERENCES shortened_urls(id),
    INDEX idx_url_id (shortened_url_id),
    INDEX idx_time (visited_at)
);
```

## Monitoring & Metrics

```
Key Metrics to Track:
├─ Total shortened URLs
├─ Active URLs
├─ Expired URLs
├─ Most visited URLs
├─ Custom alias usage rate
├─ Average URL lifespan
├─ Redirect latency
├─ Shortening latency
├─ Cache hit rate (if using cache)
└─ Database connection pool stats
```

## Summary

This URL Shortener design provides:
- ✅ Clean, maintainable code following OOP principles
- ✅ High performance with O(1) operations
- ✅ Thread-safe concurrent access
- ✅ Extensible for future requirements
- ✅ Comprehensive error handling
- ✅ Scalability pathways for growth
