# URL Shortener - Class Diagrams & Usage Guide

## Complete Class Diagram

```
┌─────────────────────────────────────────────────────────────────────────┐
│                     <<interface>> IURLStorage                           │
├─────────────────────────────────────────────────────────────────────────┤
│ + store(ShortenedURL): void                                             │
│ + getByShortCode(String): ShortenedURL                                  │
│ + getByAlias(String): ShortenedURL                                      │
│ + aliasExists(String): boolean                                          │
│ + shortCodeExists(String): boolean                                      │
│ + getByOriginalURL(String): List<ShortenedURL>                         │
│ + remove(String): void                                                  │
└─────────────────────────────────────────────────────────────────────────┘
                                    ▲
                                    │ implements
                                    │
┌─────────────────────────────────────────────────────────────────────────┐
│                          URLStorage                                     │
├─────────────────────────────────────────────────────────────────────────┤
│ - shortCodeMap: Map<String, ShortenedURL>                              │
│ - aliasMap: Map<String, ShortenedURL>                                  │
│ - originalURLMap: Map<String, List<ShortenedURL>>                     │
├─────────────────────────────────────────────────────────────────────────┤
│ + store(ShortenedURL): void                                             │
│ + getByShortCode(String): ShortenedURL                                  │
│ + getByAlias(String): ShortenedURL                                      │
│ + aliasExists(String): boolean                                          │
│ + shortCodeExists(String): boolean                                      │
│ + getByOriginalURL(String): List<ShortenedURL>                         │
│ + remove(String): void                                                  │
│ + getTotalCount(): int                                                  │
│ + getAllURLs(): Collection<ShortenedURL>                               │
└─────────────────────────────────────────────────────────────────────────┘
                                    ▲
                                    │ uses
                                    │
┌─────────────────────────────────────────────────────────────────────────┐
│                    URLShorteningService                                 │
├─────────────────────────────────────────────────────────────────────────┤
│ - storage: URLStorage                                                   │
│ - baseURL: String                                                       │
├─────────────────────────────────────────────────────────────────────────┤
│ + URLShorteningService(String baseURL)                                  │
│ + shortenURL(ShortenURLRequest): ShortenURLResponse                    │
│ + redirect(String): RedirectResponse                                    │
│ + redirectByAlias(String): RedirectResponse                            │
│ + getURLStats(String): ShortenedURL                                     │
│ + deactivateURL(String): boolean                                        │
│ + deleteURL(String): boolean                                            │
│ + cleanupExpiredURLs(): int                                             │
│ + getTotalShortenedURLCount(): int                                      │
│ - generateUniqueShortCode(): String (synchronized)                     │
└─────────────────────────────────────────────────────────────────────────┘
         ▲
         │ uses
         ├──────────────┬─────────────────┬──────────────────┐
         │              │                 │                  │
         │              │                 │                  │
  ┌──────┴──────┐  ┌────┴────┐  ┌───────┴──────┐  ┌────────┴────────┐
  │ShortenedURL │  │URLValidator │ ShortCodeGen  │  │Exception Classes│
  │(Domain)    │  │(Utility)     │ (Utility)     │  │                │
  └─────────────┘  └────────────┘ └───────────────┘  └─────────────────┘
                                                              │
                                                              ├─────────────────────┐
                                                              │                     │
                                                       ┌──────▼─────┐    ┌────────▼────┐
                                                       │URLAlready   │    │AliasAlready │
                                                       │Shortened    │    │TakenException│
                                                       └─────────────┘    └─────────────┘
```

## Request/Response Flow

```
Client
  │
  ├─────────────────────────────────────────────────────┐
  │                                                     │
  ▼                                                     │
ShortenURLRequest                              RedirectResponse
├─ originalURL: String                        ├─ originalURL: String
├─ customAlias?: String                       ├─ visitCount: long
└─ expirationTimeInMinutes?: Long             ├─ found: boolean
                                               └─ message: String
  │                                                     ▲
  ▼                                                     │
URLShorteningService.shortenURL()                       │
  │                                                     │
  ▼                                                     │
ShortenURLResponse                                      │
├─ shortCode: String                                    │
├─ shortURL: String                                     │
├─ originalURL: String                                  │
├─ customAlias?: String                                 │
├─ createdAt: long                                      │
├─ expirationTime?: Long                                │
├─ success: boolean                                     │
└─ message: String                                      │
  │                                                     │
  │ (User stores shortURL and uses it later)            │
  │                                                     │
  └────────────► URLShorteningService.redirect() ───────┘
```

## Component Dependencies

```
URLShorteningService (Core Orchestrator)
    │
    ├─► URLStorage (Data persistence)
    │       └─► Uses: ConcurrentHashMap (Thread-safe storage)
    │
    ├─► URLValidator (Utility)
    │       └─► Validates & normalizes URLs
    │
    ├─► ShortCodeGenerator (Utility)
    │       └─► Generates unique base62 codes
    │       └─► Validates custom aliases
    │
    └─► ShortenedURL (Domain model)
            └─► Represents shortened URL data
```

## Exception Hierarchy

```
java.lang.Exception
    │
    ├── URLAlreadyShortened
    │   └─ Thrown when attempting to shorten an already short URL
    │   └─ Should be caught at application level
    │
    ├── AliasAlreadyTakenException  
    │   └─ Thrown when custom alias is already in use
    │   └─ Suggests user try different alias
    │
    └── URLNotFoundException
        └─ Thrown when:
           ├─ Short code doesn't exist
           ├─ URL has expired
           └─ URL is deactivated
```

## Usage Patterns

### Pattern 1: Basic URL Shortening
```java
// Initialize service
URLShorteningService service = new URLShorteningService("https://short.url/");

// Create request
ShortenURLRequest request = new ShortenURLRequest("https://www.example.com/long-url");

// Shorten
try {
    ShortenURLResponse response = service.shortenURL(request);
    if (response.isSuccess()) {
        System.out.println("Short URL: " + response.getShortURL());
    } else {
        System.out.println("Error: " + response.getMessage());
    }
} catch (Exception e) {
    System.out.println("Exception: " + e.getMessage());
}
```

### Pattern 2: Shortening with Custom Alias
```java
ShortenURLRequest request = new ShortenURLRequest("https://www.example.com/path");
request.setCustomAlias("my-link");

try {
    ShortenURLResponse response = service.shortenURL(request);
    // Result: https://short.url/my-link
} catch (AliasAlreadyTakenException e) {
    System.out.println("Choose a different alias");
}
```

### Pattern 3: Shortening with Expiration
```java
ShortenURLRequest request = new ShortenURLRequest("https://www.example.com/offer");
request.setExpirationTimeInMinutes(24 * 60L); // 24 hours

ShortenURLResponse response = service.shortenURL(request);
// URL will be accessible for 24 hours, then return 404
```

### Pattern 4: Redirect with Visit Tracking
```java
try {
    RedirectResponse response = service.redirect("abc123");
    if (response.isFound()) {
        String originalURL = response.getOriginalURL();
        long visits = response.getVisitCount();
        // Redirect user to originalURL
        // visits now shows total number of times this URL was accessed
    }
} catch (URLNotFoundException e) {
    // Handle: URL not found, expired, or inactive
    response.sendError(404, e.getMessage());
}
```

### Pattern 5: Analytics & Statistics
```java
try {
    ShortenedURL stats = service.getURLStats("abc123");
    System.out.println("Created: " + new Date(stats.getCreatedAt()));
    System.out.println("Visits: " + stats.getVisitCount());
    System.out.println("Expires: " + 
        (stats.getExpirationTime() == null ? "Never" : new Date(stats.getExpirationTime())));
} catch (URLNotFoundException e) {
    System.out.println("URL not found");
}
```

### Pattern 6: URL Management
```java
// Deactivate a URL
service.deactivateURL("abc123");
// Now redirect("abc123") will throw URLNotFoundException

// Delete a URL
service.deleteURL("abc123");
// URL is completely removed from storage

// Cleanup expired URLs (periodic maintenance)
int cleaned = service.cleanupExpiredURLs();
System.out.println("Removed " + cleaned + " expired URLs");
```

## State Machine: URL Lifecycle

```
                    ┌─────────────────────────────┐
                    │     New URL Request         │
                    └──────────────┬──────────────┘
                                   │
                    ┌──────────────▼──────────────┐
                    │   Validate & Normalize      │
                    └──────────────┬──────────────┘
                                   │
                    ┌──────────────▼──────────────┐
                    │     Check for Conflicts     │
                    │  (short code, alias)        │
                    └──────────────┬──────────────┘
                                   │
                    ┌──────────────▼──────────────┐
                    │   Create & Store URL        │
                    │  isActive = true            │
                    │  visitCount = 0             │
                    └──────────────┬──────────────┘
                                   │
          ┌────────────────────────┼────────────────────────┐
          │                        │                        │
          │ (Redirect access)      │ (Manual action)        │
          │                        │                        │
    ┌─────▼──────┐          ┌──────▼──────┐         ┌──────┴───┐
    │  ACTIVE    │          │   ACTIVE    │         │ ACTIVE   │
    │visitCount++│          │ expiration  │         │ isActive │
    │            │          │  check      │         │ = false  │
    └─────┬──────┘          └──────┬──────┘         └──────┬───┘
          │                        │                       │
          │ (repeating)            │ (time passes)         │ (deactivate)
          │                        │                       │
          │                   ┌────▼────┐            ┌─────▼─────┐
          │                   │EXPIRED   │            │DEACTIVATED│
          │                   └────┬─────┘            └─────┬─────┘
          │                        │                       │
          └────────────┬───────────┴───────────────────────┘
                       │
                  ┌────▼────┐
                  │ DELETED  │ (via cleanup or explicit delete)
                  └──────────┘
                  
States:
ACTIVE - Normal operation, can be accessed
EXPIRED - Past expiration time, cannot be accessed
DEACTIVATED - Manually disabled, cannot be accessed
DELETED - Removed from storage
```

## Configuration Guide

### URLShorteningService Configuration
```java
// Initialize with custom base URL
URLShorteningService service = new URLShorteningService("https://custom.domain.com/s/");

// This affects the shortURL in responses
// If shortCode is "abc123":
// - With "https://short.url/" → "https://short.url/abc123"
// - With "https://custom.domain.com/s/" → "https://custom.domain.com/s/abc123"
```

### Custom Alias Rules
```
Rules for custom aliases:
├─ Format: [a-zA-Z0-9-] (alphanumeric and hyphens only)
├─ Length: 1-20 characters
├─ Uniqueness: Must be globally unique
├─ Case: Case-sensitive (github-design ≠ GitHub-Design)
└─ Reserved: Can be set by admin (e.g., prevent "admin", "api")

Examples of VALID aliases:
✓ my-link
✓ github-design
✓ article123
✓ test-2024

Examples of INVALID aliases:
✗ my link (spaces not allowed)
✗ my_link (underscores not allowed)
✗ my@link (special chars not allowed)
✗ my.link (dots not allowed)
✗ verylongaliasnamethatisgreaterthan20chars (too long)
```

### Expiration Configuration
```java
// Set expiration in minutes
request.setExpirationTimeInMinutes(30L);      // 30 minutes
request.setExpirationTimeInMinutes(60L);      // 1 hour
request.setExpirationTimeInMinutes(1440L);    // 24 hours
request.setExpirationTimeInMinutes(10080L);   // 7 days

// No expiration (permanent URL)
request.setExpirationTimeInMinutes(null);     // null = permanent

// During cleanup:
service.cleanupExpiredURLs();  // Remove all expired URLs
```

## Integration Example: REST API Wrapper

```java
// This would be a REST controller/handler
public class URLShortenerController {
    private URLShorteningService service;
    
    @PostMapping("/shorten")
    public ResponseEntity<?> shortenURL(@RequestBody ShortenURLRequest request) {
        try {
            ShortenURLResponse response = service.shortenURL(request);
            if (response.isSuccess()) {
                return ResponseEntity.ok(response);
            } else {
                return ResponseEntity.badRequest().body(response);
            }
        } catch (AliasAlreadyTakenException e) {
            return ResponseEntity.status(409).body(
                new ErrorResponse("Alias already taken", e.getMessage())
            );
        } catch (URLAlreadyShortened e) {
            return ResponseEntity.badRequest().body(
                new ErrorResponse("Invalid URL", e.getMessage())
            );
        }
    }
    
    @GetMapping("/{shortCode}")
    public ResponseEntity<?> redirect(@PathVariable String shortCode) {
        try {
            RedirectResponse response = service.redirect(shortCode);
            return ResponseEntity.status(302)
                .header("Location", response.getOriginalURL())
                .build();
        } catch (URLNotFoundException e) {
            return ResponseEntity.notFound().build();
        }
    }
    
    @GetMapping("/stats/{shortCode}")
    public ResponseEntity<?> getStats(@PathVariable String shortCode) {
        try {
            ShortenedURL stats = service.getURLStats(shortCode);
            return ResponseEntity.ok(stats);
        } catch (URLNotFoundException e) {
            return ResponseEntity.notFound().build();
        }
    }
}
```

## Failure Scenarios & Handling

```
Scenario 1: Duplicate Alias
├─ User tries: shortenURL("www.google.com", alias="github")
├─ "github" already exists from previous request
├─ Exception: AliasAlreadyTakenException
└─ Solution: User tries different alias or auto-generate

Scenario 2: Already Shortened URL
├─ User tries: shortenURL("short.url/abc123")
├─ URL looks like already shortened
├─ Exception: URLAlreadyShortened
└─ Solution: Validate input or skip this URL

Scenario 3: Invalid URL Format
├─ User tries: shortenURL("not a url")
├─ URL doesn't match regex pattern
├─ Response: ShortenURLResponse with success=false
└─ Solution: Show error message to user

Scenario 4: Expired URL Access
├─ User tries: redirect("old-link")
├─ URL was created 25 hours ago with 24hr expiration
├─ Exception: URLNotFoundException("URL has expired")
└─ Solution: Create new short URL

Scenario 5: Deactivated URL
├─ User tries: redirect("deactivated-code")
├─ URL was manually deactivated
├─ Exception: URLNotFoundException("URL is no longer active")
└─ Solution: Contact URL owner

Scenario 6: Invalid Alias Format
├─ User tries: shortenURL("www.example.com", alias="invalid@alias!")
├─ Alias contains invalid characters
├─ Response: ShortenURLResponse with success=false, message=details
└─ Solution: Use only alphanumeric and hyphens
```

## Testing Strategy

```
Unit Tests:
├─ ShortCodeGenerator
│   ├─ generateShortCode() uniqueness
│   ├─ base62 encoding/decoding
│   └─ isValidAlias() validation
│
├─ URLValidator
│   ├─ isValidURL() for various formats
│   ├─ normalizeURL() protocol addition
│   └─ isAlreadyShortened() detection
│
├─ URLStorage
│   ├─ store/retrieve operations
│   ├─ alias existence check
│   └─ concurrent access

Integration Tests:
├─ Full shortening workflow
├─ Redirect workflow
├─ Expiration handling
├─ Conflict resolution
├─ Concurrent operations
└─ Cleanup processes

Performance Tests:
├─ 1M URL storage
├─ 10K concurrent redirects
├─ Short code generation rate
└─ Cleanup performance
```

## Summary

This URL Shortener system provides a complete, working implementation with:
- ✅ Clean class hierarchies and interfaces
- ✅ Clear separation of concerns
- ✅ Comprehensive exception handling
- ✅ Thread-safe operations
- ✅ Multiple usage patterns
- ✅ Easy integration with REST APIs
- ✅ Production-ready code quality
