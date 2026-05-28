<div class="title-page">
<div class="title">System Design Mastery</div>
<div class="subtitle">Pipeline validation sample</div>
<div class="edition">Rendering test</div>
</div>

# Sample Chapter: Rate Limiter

This paragraph validates the serif body font, justification, and line spacing. We
need enough text to confirm that the body reads like a book and not like a web
page. The quick brown fox jumps over the lazy dog. Pack my box with five dozen
liquor jugs. How vexingly quick daft zebras jump. The five boxing wizards jump
quickly. Sphinx of black quartz, judge my vow.

## Functional requirements

- Limit a client to *N* requests per time window.
- Return clear "allowed / rejected" decisions with remaining quota.
- Support multiple algorithms behind one interface.

> **Key idea.** The read-modify-write on a counter must be atomic, or two threads
> both see "1 token left" and both proceed.

## High-level design

<pre class="diagram">
        ┌──────────┐      allow?      ┌──────────────┐
client ─▶│  Limiter │ ───────────────▶│ Token Bucket │
        └──────────┘ ◀─────────────── └──────────────┘
              │        yes / no              │
              ▼                              ▼
        ┌──────────┐                  refill at rate R
        │  Redis   │  (shared counter, distributed mode)
        └──────────┘
</pre>

## Code walkthrough

```java
public synchronized RateLimitResponse allowRequest(String userId) {
    refillTokens(userId, now());
    AtomicInteger tokens = bucket.get(userId);
    if (tokens.get() > 0) {
        tokens.decrementAndGet();
        return ALLOWED;
    }
    return REJECTED;
}
```

## Algorithm comparison

| Algorithm | Memory | Burst behavior | Boundary accuracy |
|---|---|---|---|
| Fixed window | O(1) | Allows 2× at edges | Low |
| Sliding log | O(req) | Exact | High |
| Token bucket | O(1) | Smooth bursts | High |

## Filler to force a second page

Lorem ipsum dolor sit amet, consectetur adipiscing elit. Sed do eiusmod tempor
incididunt ut labore et dolore magna aliqua. Ut enim ad minim veniam, quis
nostrud exercitation ullamco laboris nisi ut aliquip ex ea commodo consequat.
Duis aute irure dolor in reprehenderit in voluptate velit esse cillum dolore eu
fugiat nulla pariatur. Excepteur sint occaecat cupidatat non proident, sunt in
culpa qui officia deserunt mollit anim id est laborum. Repeated to test the
running footer across multiple pages and confirm no overlap with body text.

Lorem ipsum dolor sit amet, consectetur adipiscing elit. Sed do eiusmod tempor
incididunt ut labore et dolore magna aliqua. Ut enim ad minim veniam, quis
nostrud exercitation ullamco laboris nisi ut aliquip ex ea commodo consequat.
Duis aute irure dolor in reprehenderit in voluptate velit esse cillum dolore eu
fugiat nulla pariatur.

<div class="revision" markdown="1">

**Revision card — Rate Limiter**

- **Pattern:** Strategy (swap algorithms).
- **Hard part:** atomic check-and-decrement.
- **Scale:** move counter to Redis; accept slight over-limit for availability.

</div>
