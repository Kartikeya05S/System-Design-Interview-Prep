# Part II — Low-Level Design

We start with the LLD on purpose. A clean single-machine model is the
kernel everything else wraps around. When we get to Part III and start
sharding the database, putting a Redis cluster in front, and routing
traffic through a CDN, the *object model from this Part doesn't
change*. The Java `URLShorteningService` class becomes a stateless
microservice; the `ShortCodeGenerator` interface becomes the contract
to a key-gen service; the `URLStorage` becomes a sharded SQL repository.
The boundaries are still the same boundaries.

The repo's `Design URL Shortener/` folder is the LLD this chapter
walks. Every code block here is from the real implementation.

## Chapter 5 — The six-step LLD playbook, applied

Before drawing classes, run the six-step playbook:

1. **Scope.** Build the LLD for a single-process URL shortener that
   supports shorten, resolve, custom alias, expiration, click count.
2. **Nouns.** `LongURL`, `ShortenedURL`, `ShortCode`, `Alias`,
   `ShortenURLRequest`, `ShortenURLResponse`, `RedirectResponse`,
   `URLStorage`, `URLValidator`, `ShortCodeGenerator`,
   `URLShorteningService`.
3. **Behaviors.** Shorten = validate + generate-code + store. Resolve =
   lookup + counter-increment + return. Stats = lookup.
4. **Pattern.** Strategy for code generation (counter / hash / pool).
5. **API.**
   - `shortenURL(ShortenURLRequest) -> ShortenURLResponse`
   - `redirect(shortCode) -> RedirectResponse`
   - `redirectByAlias(alias) -> RedirectResponse`
   - `getURLStats(shortCode) -> ShortenedURL`
   - `deactivateURL(shortCode)`
   - `cleanupExpiredURLs() -> int`
6. **Hard part.** Uniqueness — the issued code must be globally
   unique, even under concurrent shorten requests, even on retry. This
   is the part of the LLD that the HLD will scale up later.

We'll spend the rest of Part II expanding each step.

## Chapter 6 — Core entities (the domain model)

Every LLD answer has the same first move: list the nouns; for each
noun decide whether it's an **entity** (has identity, ID, lifecycle)
or a **value** (no identity, immutable, equal-by-fields). For each
entity, list its fields and behaviors.

### `ShortenedURL` — the central entity

**Role.** A single durable mapping `shortCode → longURL`, plus
metadata: when it was created, when it expires, who owns it (optional),
how many times it has been clicked.

**Identity.** The `shortCode` (the 7-char base62 string) is the
primary identity. Two `ShortenedURL` objects with the same shortCode
are the same thing.

**Fields.**

```java
public class ShortenedURL {
    private final String shortCode;        // unique, 7 chars base62
    private final String longURL;          // original
    private final String customAlias;      // optional, user-chosen
    private final long createdAt;          // epoch ms
    private final Long expirationTime;     // nullable; null = never
    private boolean isActive;              // soft-delete flag
    private final String shortURLBase;     // "https://sh.rt/"
    private final AtomicLong visitCount;   // updated on each resolve
    // ... constructors, getters
}
```

**Why these fields and not others.**

- **`shortCode` is final.** Once issued, immutable. Mutating it would
  break printed QR codes.
- **`longURL` is final.** Editing the destination of a short URL is a
  separate (out-of-scope) feature.
- **`createdAt` is `long`** (epoch millis) not `Instant`. Smaller in
  memory; trivial to serialize; you can always wrap it for display.
  Storing it as `Instant` is fine too — pick a convention and stick
  with it.
- **`expirationTime` is `Long`** (boxed, nullable). A primitive `long`
  can't represent "no expiration"; we'd otherwise need a sentinel.
- **`isActive` is mutable.** Deactivation is a real operation
  (`POST /urls/{code}/deactivate`).
- **`visitCount` is `AtomicLong`.** A `long` would race; `AtomicLong`
  gives us a free-and-correct counter without a lock. **This is the
  first concurrency decision in the LLD.**

### `ShortenURLRequest` — the value object for a shorten call

**Role.** Bundles up what the caller supplies. A small, mutable DTO
because the caller composes it incrementally.

```java
public class ShortenURLRequest {
    private String originalURL;                  // required
    private String customAlias;                  // optional
    private Long expirationTimeInMinutes;        // optional
    // getters, setters, fluent builders
}
```

A common interview question: *"Why is this a separate class and not
just method parameters?"*. Three reasons:

1. **Optional parameters.** A method with `(String url, String alias,
   Long ttl)` forces the caller to pass `null` for the ones they don't
   set. Ugly.
2. **Open for extension.** Adding a `password` field tomorrow is one
   line on the DTO and one optional field on the service — no API
   churn.
3. **Validation locality.** A DTO can validate itself in a
   constructor, before any service logic touches it.

### `ShortenURLResponse` and `RedirectResponse` — the value objects for results

**Role.** Returned by the service. Carry the outcome and a small bag
of metadata for the caller.

```java
public class ShortenURLResponse {
    private final String shortCode;
    private final String shortURL;        // full short URL
    private final String originalURL;
    private final String customAlias;
    private final long createdAt;
    private final Long expirationTime;
    // ... getters
}

public class RedirectResponse {
    private final String originalURL;
    private final long visitCount;
    // ... getters
}
```

**Important convention.** The success response is *always success*. If
something went wrong, we throw — we don't return a `ShortenURLResponse`
with a `success: false` field. This is the consistency the repo
originally lacked and we fixed.

> **Why this matters more than it looks.** Mixing thrown exceptions
> with "result objects that say `success: false`" is one of the
> top-flagged LLD anti-patterns. Pick one approach and apply it
> everywhere. The repo, before our fix, threw for "alias taken" but
> returned a failure response for "invalid URL format" — inconsistent.
> After the fix, every error path throws.

### `URLValidator` — a stateless utility

**Role.** Validates a raw `longURL` string. Returns a boolean (or
throws on usage). No state, no dependencies. Could be a static method;
we keep it as a class so we can mock / extend later (e.g., add
malware-domain checks).

```java
public class URLValidator {
    private static final Pattern URL_REGEX = Pattern.compile(
        "^(https?|ftp)://[^\\s/$.?#].\\S*$");

    public static boolean isValidURL(String url) {
        if (url == null || url.isEmpty()) return false;
        // Schemes we accept; otherwise add a default scheme.
        if (!url.startsWith("http://") && !url.startsWith("https://")
                && !url.startsWith("ftp://")) {
            url = "https://" + url;
        }
        return URL_REGEX.matcher(url).matches();
    }
}
```

Two practical notes:

- **Regex URL validation is approximate.** RFC 3986 is more
  permissive than this regex. For an interview, the approximation is
  fine — name it as such.
- **We auto-prepend `https://`.** Users paste `www.example.com` and
  the system should still accept it. The actual stored URL must include
  the scheme.

### `ShortCodeGenerator` — the Strategy

**Role.** Given a request, produce a unique 7-char base62 code. **This
is the place the LLD makes its single most important pattern choice.**

```java
public interface ShortCodeGenerator {
    /** Generate a fresh code; must not collide with previously-issued codes. */
    String generateShortCode();

    /** Validate a user-supplied alias for format. */
    static boolean isValidAlias(String alias) { /* ... */ }
}
```

We'll devote a whole chapter (Chapter 7) to the three concrete
strategies.

### `URLStorage` — the repository

**Role.** In-memory store for the LLD. Becomes a sharded SQL repository
in the HLD.

```java
public class URLStorage {
    private final Map<String, ShortenedURL> shortCodeToURL =
            new ConcurrentHashMap<>();
    private final Map<String, String> aliasToShortCode =
            new ConcurrentHashMap<>();
    private final Map<String, Set<String>> longURLToShortCodes =
            new ConcurrentHashMap<>();
    private final AtomicInteger totalShortenedURLs = new AtomicInteger(0);

    public void save(ShortenedURL url) { /* ... */ }
    public ShortenedURL findByShortCode(String code) { /* ... */ }
    public ShortenedURL findByAlias(String alias) { /* ... */ }
    public boolean aliasExists(String alias) { /* ... */ }
    public void delete(String shortCode) { /* ... */ }
}
```

Two design points to defend in interviews:

- **`ConcurrentHashMap` for thread safety.** Multiple shortener-service
  threads call into storage simultaneously. The map handles
  per-bucket concurrency.
- **`AtomicInteger` for the count.** A `int` would race; an
  `AtomicInteger` gives a correct count under contention.

But **note the limit of `ConcurrentHashMap`**: a compound operation
like *"check if alias exists, then put"* is **not atomic** even with a
concurrent map. The service does this:

```java
if (storage.aliasExists(alias)) throw new AliasAlreadyTakenException(...);
storage.save(new ShortenedURL(... alias ...));
```

Two requests with the same alias can both pass the `aliasExists`
check, and both call `save`. The fix is either a global lock (heavy),
a per-alias lock (the right answer), or `putIfAbsent` semantics on
the storage method. **Knowing to call this out is a senior-level
detail.** We'll come back to it in Chapter 9.

### `URLShorteningService` — the orchestrator

**Role.** Wires the pieces together. Validates, generates a code,
stores, returns the response. Handles redirect and stats.

```java
public class URLShorteningService {
    private final URLStorage storage;
    private final ShortCodeGenerator codeGenerator;
    private final String shortURLBase;

    public synchronized String generateUniqueShortCode() { /* ... */ }
    public ShortenURLResponse shortenURL(ShortenURLRequest req) { /* ... */ }
    public RedirectResponse redirect(String shortCode) { /* ... */ }
    public RedirectResponse redirectByAlias(String alias) { /* ... */ }
    public ShortenedURL getURLStats(String shortCode) { /* ... */ }
    public void deactivateURL(String shortCode) { /* ... */ }
    public int cleanupExpiredURLs() { /* ... */ }
}
```

**Why a `synchronized generateUniqueShortCode()`.** The repo's
generator is a counter; the counter must not return the same value
twice. We'll see this in detail in the next chapter.

## Chapter 7 — The signature pattern: Strategy for code generation

The most interesting design decision in the LLD is **how to pick the
short code**. There are three serious answers, and choosing among them
is *the* discussion an interviewer wants to have. We make the choice
pluggable via the **Strategy pattern** so we don't have to commit at
the LLD level.

```text
ShortCodeGenerator (interface)
        │
        ├── CounterBasedShortCodeGenerator
        ├── HashBasedShortCodeGenerator
        └── PreGeneratedPoolShortCodeGenerator
```

### Strategy 1 — Counter-based base62

**Idea.** Maintain a monotonic 64-bit counter. To generate a code,
post-increment the counter and base62-encode the result.

```java
public class CounterBasedShortCodeGenerator implements ShortCodeGenerator {
    private final AtomicLong counter = new AtomicLong(1);
    private static final String CHARS =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";

    @Override
    public String generateShortCode() {
        long id = counter.getAndIncrement();
        return toBase62(id);
    }

    private String toBase62(long n) {
        StringBuilder sb = new StringBuilder();
        while (n > 0) {
            sb.append(CHARS.charAt((int)(n % 62)));
            n /= 62;
        }
        // Pad to 7 chars to keep length stable across counter values.
        while (sb.length() < 7) sb.append(CHARS.charAt(0));
        return sb.reverse().toString();
    }
}
```

**Pros.**
- **Zero collisions by construction.** A monotonic counter can't repeat.
- **Predictable storage.** No need to check uniqueness; it's guaranteed.
- **Cache-friendly.** Sequential codes mean close-in-time URLs share
  cache lines (if anyone cares).

**Cons.**
- **Codes are sequential and guessable.** `aB3xQ` followed by `aB3xR`.
  An attacker can scrape your URLs by walking the counter. Bad.
- **A single counter is a write-time bottleneck.** Even
  `AtomicLong.getAndIncrement` serializes on a single cache line; not
  a problem at 3.5K/s, deadly at 1M/s.
- **Distributing the counter** across nodes is itself a problem
  (Snowflake-style sharded counters, ZooKeeper-managed allocations).

**Where it wins.** Internal/private shorteners (a company's intranet);
ones where guessability is fine.

### Strategy 2 — Hash-based

**Idea.** `code = base62(hash(longURL))[0..6]`. Same long URL always
hashes to the same short code — a cute idempotency property.

```java
public class HashBasedShortCodeGenerator implements ShortCodeGenerator {
    @Override
    public String generateShortCode(String longURL) {
        byte[] bytes = MessageDigest.getInstance("SHA-256")
                                    .digest(longURL.getBytes());
        long n = ByteBuffer.wrap(bytes).getLong();   // first 8 bytes
        return toBase62(n & 0x7fffffffffffffffL).substring(0, 7);
    }
}
```

**Pros.**
- **Idempotent.** Shortening the same URL twice gives the same code —
  the caller doesn't even need an idempotency key.
- **Stateless generation.** No counter to maintain.
- **Trivially distributable.** Two nodes generate the same code for
  the same URL with no coordination.

**Cons.**
- **Collisions are real.** Two different long URLs may hash to the
  same first 8 base62 chars. Birthday paradox at the 62⁷ keyspace
  starts to bite around 2 million entries. You need a **collision
  resolution** strategy: re-hash with a salt, or fall back to a
  counter for the colliding entry.
- **The cute idempotency property cuts both ways.** A user wanting two
  different short URLs for the same long URL (e.g., to track two
  campaigns separately) can't.
- **No expiry-aware behavior.** If `code(X)` was issued, expired, and
  recycled, hashing again gives the same code — even if it now points
  to something else. Confusing.

**Where it wins.** Small-scale or single-user systems; when
idempotency-by-URL is a feature.

### Strategy 3 — Pre-generated pool (the recommended answer)

**Idea.** A separate **key-generation service** continuously generates
unique base62 codes and stuffs them into a pool (a Redis sorted set
or a Kafka topic, or a dedicated KGS table). API servers pull a batch
(say 1,000) at a time and hand them out.

```text
                     batch of 1000
┌─────────────────┐ ─────────────▶ ┌──────────────────┐
│ Key-gen service │                │ App server #1    │
│ (generates IDs  │                │  (uses 1 per      │
│  into a pool)   │                │   shortenURL call)│
└─────────────────┘ ─────────────▶ └──────────────────┘
                     ▲
                     └──── pool: Redis list of available IDs
```

**Pros.**
- **Zero collisions by construction.** Each ID is minted by a process
  that owns its range; no other process can mint the same one.
- **Fast on the API path.** Issuing a code is `pop from local batch`
  — nanoseconds.
- **Codes are not sequential or guessable** (the KGS can shuffle the
  output).
- **The API server can crash** without losing the system's invariants
  — its current local batch is wasted (small leak), but no duplicates.

**Cons.**
- **Operational footprint.** One more service to deploy, monitor,
  scale.
- **Pool exhaustion is a real risk.** A traffic spike can drain the
  pool; the KGS must keep up.
- **More complex than the counter.** Two systems (KGS + app), not one.

**Where it wins.** Production-grade public shorteners — TinyURL,
bit.ly, Twitter t.co. The standard answer in interviews.

### A summary table

| Strategy | Memory | Coordination | Guessable? | Collisions | Default |
|---|---|---|---|---|---|
| Counter-based | O(1) | Single counter is hot | Yes | No | Internal use |
| Hash-based | O(1) | None | No (high entropy) | Yes (rare) | Small-scale |
| Pre-generated pool | Small (batch) | KGS service | Configurable | No | **Production** |

### Why we use Strategy here (and not just hard-code one)

The interview-level reason: at the LLD scale (single process), the
counter works fine. At the HLD scale (millions/sec across regions),
only the pool works. **By making it pluggable, the same service code
works at both scales** — we swap the generator, not the service.

This is the entire point of the Strategy pattern: **separate the
choice of algorithm from the orchestration**.

The repo's implementation uses `ShortCodeGenerator` as a static
utility (no abstract interface yet) for simplicity; promoting it to
an interface is one refactor away. In the HLD version we'd
absolutely use the interface — different environments use different
generators (dev = counter; prod = pool).

## Chapter 8 — Code walkthrough: the happy path

Let's walk the full LLD code, top to bottom, for the most important
flow — `shortenURL`.

### Entry: the public API

```java
public ShortenURLResponse shortenURL(ShortenURLRequest request)
        throws URLAlreadyShortened, AliasAlreadyTakenException {

    String originalURL = request.getOriginalURL();
    String customAlias = request.getCustomAlias();
    Long ttl = request.getExpirationTimeInMinutes();
```

We pull fields out of the request. We don't trust the request — the
next lines validate.

### Validation: fail-fast

```java
    if (!URLValidator.isValidURL(originalURL)) {
        throw new IllegalArgumentException(
                "Invalid URL format: " + originalURL);
    }
```

A bad input is **a thrown `IllegalArgumentException`**. This is the
consistency we mentioned earlier — every error path throws. The
caller sees a clean exception, not a response-with-`success: false`.

### Deduplication: was this exact URL already shortened?

```java
    Set<String> existing = storage.findShortCodesByLongURL(originalURL);
    if (existing != null && !existing.isEmpty()) {
        throw new URLAlreadyShortened(
                "URL already shortened: " + originalURL);
    }
```

This is a **design decision**, not a hard requirement. We can choose:

- **Reject duplicates** (the repo's current behavior). One short URL
  per long URL, ever.
- **Allow duplicates** (the more common production answer). Different
  callers may want different codes for the same URL (campaign
  tracking, ownership).

The repo chose the first; in production you'd usually choose the
second. **Either is defensible; just say which.**

### Custom alias handling

```java
    String shortCode;
    if (customAlias != null && !customAlias.isEmpty()) {
        if (!ShortCodeGenerator.isValidAlias(customAlias)) {
            throw new IllegalArgumentException(
                    "Invalid alias format. Use alphanumeric and hyphens "
                  + "only (max 20 chars)");
        }
        if (storage.aliasExists(customAlias)) {
            throw new AliasAlreadyTakenException(
                    "Alias '" + customAlias + "' is already taken");
        }
        shortCode = customAlias;
    } else {
        shortCode = generateUniqueShortCode();
    }
```

**Two validations** on the alias:

1. **Format** — alphanumeric + hyphens, max 20 chars. Stops weird
   characters (`/`, `?`, `#`) that break URL parsing downstream.
2. **Uniqueness** — but we noted earlier this is a **race**: between
   `aliasExists` and `save`, another request could win.

The right answer (one we'd implement in production) is to push the
uniqueness check into `storage.save`:

```java
boolean storage.saveIfAliasFree(ShortenedURL url)  // returns false on conflict
```

with a **database-level unique constraint** on `alias` to guarantee
the invariant at the deepest layer. The repo's LLD does it in service
code with a tiny race; in HLD we move it to the DB.

### Generating a unique short code (when no alias)

```java
public synchronized String generateUniqueShortCode() {
    String shortCode;
    int attempts = 0;
    int maxAttempts = 10;
    do {
        shortCode = ShortCodeGenerator.generateShortCode();
        attempts++;
    } while (storage.findByShortCode(shortCode) != null
             && attempts < maxAttempts);
    if (attempts >= maxAttempts) {
        throw new RuntimeException("Could not generate unique short code");
    }
    return shortCode;
}
```

**Three things to notice.**

1. **The whole method is `synchronized`.** Two threads must not
   generate the same code, even if they both somehow get the same
   counter snapshot (we use `AtomicLong`, but the post-existence-check
   is the race).
2. **The retry loop.** With the counter strategy, we know we won't
   collide. With the hash strategy, we might — and a retry-with-salt
   is the right fix.
3. **Max-attempts guard.** Defensive against pathological cases. In
   normal operation we never retry; if we do, something is wrong and
   we want a loud failure, not an infinite loop.

### Constructing and saving

```java
    long createdAt = System.currentTimeMillis();
    Long expirationTime = null;
    if (ttl != null) {
        expirationTime = createdAt + (ttl * 60 * 1000);
    }

    ShortenedURL shortened = new ShortenedURL(
            shortCode, originalURL, customAlias,
            createdAt, expirationTime, shortURLBase);

    storage.save(shortened);

    return buildShortenURLResponse(shortened);
}
```

**Notice the order.** We construct first, then save. If save throws
(disk error, alias race), we've not partially-modified anything else.
The `ShortenedURL` is constructed in its final form; saving is the
atomic boundary.

### Returning the response

```java
private ShortenURLResponse buildShortenURLResponse(ShortenedURL url) {
    ShortenURLResponse r = new ShortenURLResponse();
    r.setShortCode(url.getShortCode());
    r.setShortURL(url.getShortURL());
    r.setOriginalURL(url.getLongURL());
    r.setCustomAlias(url.getCustomAlias());
    r.setCreatedAt(url.getCreatedAt());
    r.setExpirationTime(url.getExpirationTime());
    return r;
}
```

A **small builder** that maps the entity to the response DTO.
Production code would use a mapper library; the manual version is fine
for an LLD interview and easier to read.

## Chapter 9 — The redirect path

The other side of the system: **resolving a code to a URL**. This is
the read path — 100× hotter than the write path.

```java
public RedirectResponse redirect(String shortCode)
        throws URLNotFoundException {

    ShortenedURL url = storage.findByShortCode(shortCode);
    if (url == null) {
        throw new URLNotFoundException(
                "Short code not found: " + shortCode);
    }
    if (!url.isActive()) {
        throw new URLNotFoundException(
                "URL has been deactivated: " + shortCode);
    }
    if (url.isExpired()) {
        throw new URLNotFoundException(
                "URL has expired: " + shortCode);
    }
    url.incrementVisitCount();

    RedirectResponse r = new RedirectResponse();
    r.setOriginalURL(url.getLongURL());
    r.setVisitCount(url.getVisitCount());
    return r;
}
```

**Four checks** before we redirect:

1. **Existence.** A 404 means the code was never issued.
2. **Active.** A code can be deactivated (`POST /urls/{code}/deactivate`).
3. **Expiration.** A code with a TTL past its expiry.
4. **The increment.** `AtomicLong.incrementAndGet` — atomic, no lock.

**Notice the lazy expiry.** We don't have a background thread deleting
expired URLs; we check on read. A separate `cleanupExpiredURLs()`
batch job sweeps and reclaims space. This is the right trade-off at
LLD scale: read paths are O(1); cleanup is amortized.

### Why we don't update the count on the URL row in HLD

The LLD increments the count on the URL object. **In HLD we will
not.** Every redirect is a write to the URL's row — and most of
those reads come from a cache, so the row doesn't even see them, but
the writes still pile up. The HLD chapter does the redirect as a
fire-and-forget event to Kafka; an aggregator updates a separate
counts table.

For the LLD, the in-place atomic increment is fine. It's a clean
example of *the same problem looking different at different scales*.

## Chapter 10 — Concurrency in the LLD

Let's enumerate every race the LLD code has, and how each is fixed.

### Race 1 — Two threads generating the same code

**Scenario.** Counter-based generator returns `getAndIncrement()`. A
second thread reads the next value. So far, fine.

But the **check-then-save** for alias has a race. And the
**generate-then-check-existing** for the counter-with-retry has a race.

**Fix in the LLD.** `synchronized generateUniqueShortCode()` and
`synchronized` on the alias-uniqueness compound.

**Fix in HLD.** Database-level unique constraint on `short_code` and
`alias`. The DB is the ultimate serializer.

### Race 2 — Concurrent reads of an expiring URL

**Scenario.** Thread A reads at `expires_at - 1ms`; thread B reads at
`expires_at + 1ms`. A succeeds; B 404s. **Is this correct?**

Yes. The semantics of expiration are "after `expires_at`, the URL is
gone." Both threads have well-defined behavior; neither sees an
inconsistent intermediate state.

**Fix:** none needed. The `volatile`-backed `expirationTime` field is
sufficient.

### Race 3 — Concurrent count increments

**Scenario.** 1000 threads all `incrementVisitCount()` for the same
URL.

**Fix.** `AtomicLong.incrementAndGet()`. Lock-free, correct.

### Race 4 — Concurrent shorten + read of the same alias

**Scenario.** Thread A shortens with alias `acme`. Thread B reads
`/acme` a millisecond later. Does B see A's URL?

The `ConcurrentHashMap` provides happens-before: once A's `save`
returns, B's read sees the URL. **Correct.**

### Race 5 — Concurrent shorten of two different aliases that conflict

**Scenario.** Threads A and B both shorten with alias `acme`. Without
`synchronized` they can both pass the `aliasExists` check, both call
`save`, both think they won.

**Fix in LLD.** A `synchronized` block over `aliasExists` + `save`.
The repo currently relies on storage-level guarantees; in production
we push the uniqueness to the database constraint.

### Summary

| Race | Fix in LLD | Fix in HLD |
|---|---|---|
| Counter generates duplicates | `AtomicLong.getAndIncrement` | KGS pool |
| Alias check-then-save | `synchronized` block | DB unique constraint |
| Concurrent visit count | `AtomicLong.incrementAndGet` | Kafka + aggregator |
| Read of expiring URL | Lazy check is fine | Lazy + cleanup job |

## Chapter 11 — Testing approach

The LLD code is deliberately easy to test. Two layers:

### Unit tests (one class at a time)

| Class | Tests |
|---|---|
| `URLValidator` | Valid URLs accepted; invalid rejected; `www.` auto-prefix; FTP accepted |
| `ShortCodeGenerator` (counter) | First call → smallest base62 code; codes are unique and monotonic; padding to 7 chars |
| `ShortCodeGenerator.isValidAlias` | Length, allowed chars, hyphens at boundaries |
| `URLStorage` | Save then findByShortCode → same entity; findByAlias works; aliasExists |
| `ShortenedURL` | `isExpired()` correct at boundary; `incrementVisitCount` atomic under 1K threads |

### Integration tests (the service)

| Scenario | Assertion |
|---|---|
| Shorten a URL | Response has a 7-char code; `redirect(code)` returns the long URL |
| Shorten with alias | `redirectByAlias(alias)` works |
| Shorten with expiration | After TTL, `redirect` throws `URLNotFoundException` |
| Duplicate alias | Second shorten throws `AliasAlreadyTakenException` |
| Invalid URL | Shorten throws `IllegalArgumentException` |
| Concurrent shorten | 1,000 threads shorten different URLs → 1,000 distinct codes |
| Visit count under load | 10K visits → count == 10K (no lost updates) |

### Loose ends interviewers love to ask about

- **Idempotency of shorten.** If the caller retries with the same
  request, do they get the same shortCode? In the LLD: yes (because
  we reject duplicate URLs). In production with the pool generator:
  no, unless the API requires an idempotency key. Both are
  defensible; say which you've picked.

- **What about case-insensitive aliases?** A real consumer service
  often normalizes (`Acme` and `acme` collide). Decide and implement
  consistently.

- **What happens at exactly `expires_at`?** Define: "expired at and
  after" or "expired strictly after". The repo uses strictly after
  via `currentTimeMillis() > expirationTime`. Either is fine — pick
  one and document.

## Chapter 12 — Trade-offs at the LLD level

| Choice | Take | Pay |
|---|---|---|
| `synchronized generateUniqueShortCode` | Simple, correct under contention | Single-threaded code-gen — fine at LLD scale |
| `ConcurrentHashMap` for storage | Lock-free reads, segmented writes | Compound ops still need explicit synchronization |
| `AtomicLong` for visit count | Lock-free correctness | Becomes a write hotspot — in HLD we move to Kafka |
| Strategy for code generation | Plug-in counter/hash/pool | One more interface (worth it) |
| Throw on every error | Consistent API | Caller writes more `catch` blocks |
| Reject duplicate URLs | Idempotent service | Loses the "two campaigns, same URL" use case |
| Lazy expiry on read | O(1) read; no background thread | Stale entries linger until cleanup |

The LLD is a **template that doesn't lie**: every concurrency
trade-off and every design choice you make in this Part survives —
literally translates — into the HLD design in Part III.

## Chapter 13 — Wrap-up of Part II

If Part I produced one sentence (*"read-heavy, eventually-consistent,
sub-50ms reads"*), Part II produces a class diagram and a method-level
plan. The five things that should be on your whiteboard if you stand
up and walk through the LLD:

1. **Six core classes.** `ShortenedURL`, `URLValidator`,
   `ShortCodeGenerator` (interface), `URLStorage`,
   `URLShorteningService`, plus request/response DTOs.
2. **One signature pattern.** Strategy for code generation.
3. **One concurrency lesson.** `synchronized` around the
   compound check-then-act; `AtomicLong` for counters.
4. **One consistency choice.** Throw on every error path. No
   `success: false`.
5. **One named hard part.** Globally unique code generation —
   solved with a counter at LLD scale, with a key-gen pool at HLD
   scale.

That's the whole interview's worth of LLD content. Part III takes the
same diagram and stretches it across data centers.
