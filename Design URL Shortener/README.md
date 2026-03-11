# URL Shortener System - Low Level Design

## Overview
A comprehensive URL Shortening service that automatically generates unique short URLs, supports custom aliases, handles expiration, tracks visits, and provides a clean, extensible design following object-oriented principles.

## Functional Requirements

### ✅ Implemented Features
1. **Automatic Short URL Generation** - Generates unique, minimal short codes for any URL
2. **Custom Aliases** - Users can optionally specify custom aliases (e.g., `github-design`)
3. **Expiration Dates** - Optional expiration time for temporary short URLs
4. **URL Redirection** - Redirect from short URL to original URL
5. **Conflict Handling** - Gracefully handles duplicate aliases
6. **Visit Tracking** - Counts and stores the number of times each short URL is accessed

## Non-Functional Requirements

### ✅ Implemented Design Principles
1. **Uniqueness** - Each short URL is globally unique using incremental counter + base62 encoding
2. **Extensibility** - Storage layer can easily be replaced (DB, Cache, File storage)
3. **Maintainability** - Clean separation of concerns with single-responsibility principle

## Architecture & Design Patterns

### Class Diagram

```
┌─────────────────────────────────────────────────────┐
│                URLShorteningService                 │
│  (Main orchestrator for all URL operations)         │
├─────────────────────────────────────────────────────┤
│ - shortenURL(request): response                     │
│ - redirect(shortCode): redirectResponse             │
│ - redirectByAlias(alias): redirectResponse          │
│ - getURLStats(shortCode): ShortenedURL              │
│ - deactivateURL(shortCode): boolean                 │
│ - deleteURL(shortCode): boolean                     │
│ - cleanupExpiredURLs(): int                         │
└─────────────────────────────────────────────────────┘
           │
           ├─────────────────────────────────────────┬────────────────────┬──────────────────┐
           │                                         │                    │                  │
    ┌──────▼──────────┐  ┌────────────────────┐  ┌──▼─────────────┐  ┌──▼──────────────┐
    │   URLStorage    │  │ ShortCodeGenerator │  │  URLValidator  │  │  ShortenedURL   │
    │ (Data Layer)    │  │  (Encoding Logic)  │  │ (URL Validation)│ │  (Domain Model) │
    ├─────────────────┤  ├────────────────────┤  ├────────────────┤  ├─────────────────┤
    │ - shortCodeMap  │  │ generateShortCode()│  │ isValidURL()   │  │ - shortCode     │
    │ - aliasMap      │  │ encodeBase62()     │  │ normalizeURL() │  │ - originalURL   │
    │ - originalMap   │  │ isValidAlias()     │  │isAlreadyShorte │ │ - customAlias   │
    │                 │  │                    │  │    ned()       │  │ - visitCount    │
    │ store()         │  └────────────────────┘  └────────────────┘  │ - expirationTime│
    │ getByShortCode()│                                               │ - isActive      │
    │ getByAlias()    │                                               │ - hasExpired()  │
    │ remove()        │                                               │ - isAccessible()│
    └─────────────────┘                                               └─────────────────┘
           ▲
           │ stores/retrieves
           │
    ┌──────┴──────────────────────────────────────────────────────────┐
    │                    Request/Response Objects                      │
    ├───────────────────────────────────────────────────────────────────┤
    │  ShortenURLRequest         ShortenURLResponse                    │
    │  - originalURL             - shortCode                          │
    │  - customAlias             - shortURL                           │
    │  - expirationTime          - success                            │
    │                                                                   │
    │  RedirectResponse                                               │
    │  - originalURL                                                  │
    │  - visitCount                                                   │
    │  - found                                                        │
    └───────────────────────────────────────────────────────────────────┘
```

## Key Components

### 1. **ShortenedURL** (Domain Model)
Represents a shortened URL entry with all metadata:
- `shortCode`: Unique identifier
- `originalURL`: The long URL
- `customAlias`: Optional user-defined alias
- `createdAt`: Creation timestamp
- `expirationTime`: Optional expiration
- `visitCount`: Number of accesses
- `isActive`: Whether the URL is active
- **Methods**: `hasExpired()`, `isAccessible()`

### 2. **URLShorteningService** (Business Logic)
Main orchestrator handling all operations:
- **shortenURL()**: Create a new shortened URL
- **redirect()**: Get original URL and increment visits
- **redirectByAlias()**: Redirect using custom alias
- **getURLStats()**: Retrieve statistics
- **deactivateURL()**: Disable a URL
- **deleteURL()**: Remove a URL
- **cleanupExpiredURLs()**: Periodic maintenance task

### 3. **URLStorage** (Data Access Layer)
Manages persistent storage with three maps:
- `shortCodeMap`: Fast lookup by short code (O(1))
- `aliasMap`: Fast lookup by custom alias (O(1))
- `originalURLMap`: Track all aliases for an original URL
- **Thread-Safe**: Uses `ConcurrentHashMap` for concurrent access
- **Extensible**: Can be replaced with database or cache

### 4. **ShortCodeGenerator** (Utility)
Generates unique short codes using base62 encoding:
- **Algorithm**: Combines timestamp + incrementing counter
- **Encoding**: Base62 (0-9, A-Z, a-z)
- **Uniqueness**: Guaranteed via synchronized counter
- **Validation**: Validates custom alias format
- **Size**: Typical short code is 6-8 characters

### 5. **URLValidator** (Utility)
Validates and normalizes URLs:
- Regex-based URL validation
- Automatically adds `https://` protocol if missing
- Detects already-shortened URLs

### 6. **Request/Response Objects**
- **ShortenURLRequest**: Encapsulates shortening parameters
- **ShortenURLResponse**: Returns created short URL details
- **RedirectResponse**: Returns original URL and stats

## Algorithm Details

### Short Code Generation
```
1. Get current timestamp (milliseconds)
2. Get incrementing counter value
3. Combine: (timestamp << 20) | (counter & 0xFFFFF)
4. Convert to base62 string
5. Result: ~6-8 character unique code
```

### Uniqueness Strategy
- Uses incremental counter to guarantee uniqueness
- Thread-safe synchronized generation
- Collision detection prevents duplicate short codes
- Custom aliases checked before assignment

### Expiration Handling
- Expiration time stored as millisecond timestamp
- `isAccessible()` checks both active status and expiration
- Expired URLs throw `URLNotFoundException`
- Periodic cleanup can remove expired entries

## Exception Hierarchy

```
Exception
├── URLAlreadyShortened (when URL is already shortened)
├── AliasAlreadyTakenException (when custom alias exists)
└── URLNotFoundException (when short URL not found or expired)
```

## Usage Examples

### Create a simple short URL
```java
ShortenURLRequest request = new ShortenURLRequest("www.google.com");
ShortenURLResponse response = service.shortenURL(request);
// Returns: https://short.url/abc123
```

### Create with custom alias
```java
ShortenURLRequest request = new ShortenURLRequest("www.github.com/design-patterns");
request.setCustomAlias("github-design");
ShortenURLResponse response = service.shortenURL(request);
// Returns: https://short.url/github-design
```

### Create with expiration (30 minutes)
```java
ShortenURLRequest request = new ShortenURLRequest("www.example.com/temp-offer");
request.setExpirationTimeInMinutes(30L);
ShortenURLResponse response = service.shortenURL(request);
```

### Redirect to original URL
```java
RedirectResponse response = service.redirect("abc123");
System.out.println(response.getOriginalURL());  // www.google.com
System.out.println(response.getVisitCount());   // 1
```

### Get statistics
```java
ShortenedURL stats = service.getURLStats("abc123");
System.out.println("Visits: " + stats.getVisitCount());
System.out.println("Created: " + new Date(stats.getCreatedAt()));
```

## Design Patterns Used

### 1. **Service Layer Pattern**
`URLShorteningService` acts as the main service interface handling business logic.

### 2. **Data Access Object (DAO) Pattern**
`URLStorage` abstracts data persistence, making it replaceable.

### 3. **Immutable Request/Response Objects**
Encapsulates input/output with clear contracts.

### 4. **Utility Classes**
`ShortCodeGenerator` and `URLValidator` provide reusable utilities.

### 5. **Strategy Pattern** (Extensible)
Storage can implement different strategies (in-memory, database, cache).

## Extensibility Points

### 1. **Storage Implementation**
Current: In-memory using ConcurrentHashMap
Future: Implement with:
- Relational database (MySQL, PostgreSQL)
- NoSQL database (MongoDB)
- Cache system (Redis)

```java
public interface IURLStorage {
    void store(ShortenedURL url);
    ShortenedURL getByShortCode(String code);
    // ...
}
```

### 2. **Short Code Generation Strategy**
Current: Base62 encoding
Future: Implement alternative strategies:
- Hashing-based
- Random alphanumeric
- Custom format

### 3. **Expiration Policy**
- TTL-based cleanup
- Scheduled batch deletion
- Lazy expiration on access

### 4. **Analytics**
- Track popular URLs
- Geographic distribution
- Referrer information
- Device/browser stats

### 5. **Access Control**
- User authentication
- Per-user URL limits
- Rate limiting

## Complexity Analysis

| Operation | Time Complexity | Space Complexity |
|-----------|-----------------|------------------|
| Generate short code | O(log n) | O(1) |
| Store URL | O(1) | O(1) |
| Redirect by code | O(1) | O(1) |
| Redirect by alias | O(1) | O(1) |
| Cleanup expired | O(n) | O(1) |
| Get stats | O(1) | O(1) |

**n** = number of shortened URLs

## Constraints & Assumptions

1. **Uniqueness**: Short codes must be unique across all users
2. **No User Authentication**: System assumes trusted access
3. **In-Memory Storage**: Uses RAM (suitable for single server)
4. **No Distributed System**: Single instance (no replication)
5. **Synchronous Operations**: No async/batch processing
6. **Concurrent Access**: Thread-safe via ConcurrentHashMap

## Future Enhancements

1. **Database Persistence** - Store URLs in persistent DB
2. **Distributed System** - Support multiple servers with shared storage
3. **Rate Limiting** - Prevent abuse
4. **Analytics Dashboard** - View URL statistics
5. **User Management** - Per-user URLs and limits
6. **API Gateway** - REST/GraphQL interface
7. **Caching Layer** - Redis for frequently accessed URLs
8. **Batch Operations** - Create multiple short URLs at once
9. **Custom Domain Support** - Use branded short domains
10. **QR Code Generation** - Generate QR codes for short URLs

## Performance Characteristics

- **URL Shortening**: ~1-2ms
- **Redirection**: <1ms
- **Storage Lookup**: O(1) constant time
- **Scalability**: ~1M URLs in memory ≈ 1GB RAM (assuming 1KB per entry)

## Running the Demo

```bash
cd Design\ URL\ Shortener
javac *.java
java URLShorteningDemo
```

The demo includes 14 comprehensive tests covering:
1. Simple URL shortening
2. Custom aliases
3. Expiration dates
4. Combined features
5. Redirects
6. Duplicate alias detection
7. Invalid input handling
8. Statistics tracking
9. Not found errors
10. Deactivation
11. And more...

## Conclusion

This URL Shortener system provides a clean, extensible design that successfully implements all functional requirements while maintaining:
- **High performance** through O(1) lookups
- **Clean architecture** with separation of concerns
- **Extensibility** for future enhancements
- **Thread-safety** for concurrent operations
- **Robust error handling** for edge cases
