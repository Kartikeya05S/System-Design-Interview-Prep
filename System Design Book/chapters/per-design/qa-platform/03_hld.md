# Part III — High-Level Design

The LLD's in-memory maps become a sharded SQL store with a
page-render cache fronting it. The Observer becomes a Kafka
consumer.

Alex Xu's four steps.

## Chapter 11 — Step 1 recap

From Part I:
- 200M page views/day; 5K writes/sec; 60 votes/sec.
- ~2 TB total storage.
- 100:1 read:write ratio.
- 2500 reads/sec at origin after CDN absorption.

Dominant qualities: **read-heavy, eventually-consistent,
cached-render, derived-reputation**.

## Chapter 12 — Step 2: propose the design

### 12.1 The architecture

<pre class="diagram">
                              READ PATH
                              ─────────
   user ─▶ ┌─────┐ ─▶ ┌──────────────────┐ ─▶ ┌──────────────┐
           │ CDN │    │ Page render cache │    │ Render service│
           │     │    │ (Redis: HTML by   │    │ (rare miss)   │
           │     │    │ question_id:ver)  │    └──────┬───────┘
           └─────┘    └──────────────────┘            │
                                                       ▼
                                              ┌────────────────┐
                                              │ Posts DB       │
                                              │ (sharded by    │
                                              │  question_id)  │
                                              └────────────────┘

                              WRITE PATH
                              ──────────
   user ─▶ Posts API ─▶ ┌──────────────┐ ─▶ ┌────────────┐
                        │ Posts service │    │ Posts DB   │
                        └──────┬────────┘    └─────┬──────┘
                                │ on success            │ CDC
                                ▼                       ▼
                       Bump version             ┌────────────┐
                       Invalidate cache         │ Kafka      │
                                                 └─────┬──────┘
                                                       │
                       ┌───────────────────────────────┼─────────────┐
                       ▼                               ▼              ▼
                Reputation worker              Search updater   Moderation
                (vote → user.rep)              (CDC → ES)       (auto-flag)

                              SEARCH PATH
                              ───────────
   user ─▶ Search API ─▶ ┌──────────────────┐
                          │ Elasticsearch    │
                          │ (CDC-fed)         │
                          └──────────────────┘
</pre>

**Reading the diagram.** Three paths:

**Read path (top):** Standard CDN → page-cache (HTML by
`(question_id, version)`) → render service → DB. Most reads
absorbed by CDN; the page cache absorbs the rest.

**Write path (middle):** Posts API → Posts DB → CDC → Kafka →
consumers. The `version` of the question is bumped on any change;
the page cache is invalidated; the new render comes from a cache
miss.

**Search path (bottom):** Elasticsearch is updated via CDC; users
query it directly.

### 12.2 API contract

```text
POST /v1/questions
  body: { title, body, tags }
  → 201 { questionId }

POST /v1/questions/{id}/answers
  body: { body }
  → 201 { answerId }

POST /v1/posts/{id}/votes
  body: { value: 1 | -1 }
  Idempotency-Key: required
  → 201 { newScore }

POST /v1/questions/{id}/accept
  body: { answerId }
  → 200

GET /v1/questions/{id}
  → 200 { rendered HTML }   (or JSON; CDN-cached)

GET /v1/search?q=...&tag=...&sort=...
  → 200 { hits: [...] }
```

### 12.3 Data model

```text
users
  user_id PK, username, email_hash, reputation, joined_at

questions                                (sharded by question_id)
  question_id PK, user_id, title, body, status,
  vote_count, answer_count, view_count, accepted_answer_id,
  version                                ← bumped on any change
  created_at, last_activity_at

answers                                   (sharded by question_id, joined)
  answer_id PK, question_id, user_id, body,
  vote_count, accepted, created_at

comments
  comment_id PK, parent_type, parent_id, user_id, body, created_at

votes                                     (sharded by user_id)
  user_id, post_id, value (1 or -1), created_at
  PK (user_id, post_id)                   ← uniqueness

vote_events                               (Kafka topic, audit + replay)
  event_id, user_id, post_id, value, ts

tags
  tag_id PK, name, question_count

question_tags
  question_id, tag_id

page_render_cache                          (Redis)
  key: page:q:{question_id}:v:{version}
  val: serialized HTML
  TTL: 24 h (refresh on access)
```

**Key storage decisions:**
- **`(user_id, post_id)` PK on votes** = automatic uniqueness.
- **`version` column on questions** = page-cache invalidation key.
- **Vote events on Kafka** = replayable audit + reputation
  derivation.

## Chapter 13 — Step 3: Deep dive — the page-render cache

The single biggest performance optimization. Each question page is
**rendered HTML cached by (question_id, version)**.

### 13.1 The cache key

```text
page:q:{question_id}:v:{version}
```

The `version` is bumped on any change to the question or its
answers / comments / votes. Old cached versions become unreachable;
they expire from cache naturally.

### 13.2 The version bump

```python
def on_post_change(post):
    # post mutation persisted; now bump cache version.
    question_id = post.question_id
    db.execute("UPDATE questions SET version = version + 1 "
               "WHERE question_id = ?", question_id)
    # New version is now in the DB; future readers will see it
    # in their cache-key construction.
```

The next read:
```python
def render_page(question_id):
    version = db.query("SELECT version FROM questions WHERE id = ?", question_id)
    key = f"page:q:{question_id}:v:{version}"
    cached = redis.get(key)
    if cached:
        return cached
    # Cache miss: render and store.
    html = render(question_id, version)
    redis.setex(key, 86400, html)
    return html
```

**Two reads of the DB on a cache miss** (one for version, one for
content). Acceptable; misses are rare.

### 13.3 Render is expensive

```text
rendering a question page:
   - load question (1 row)
   - load answers (N rows, sorted by score)
   - load comments (M rows on question + each answer)
   - load user metadata (~K rows)
   - syntax-highlight code blocks
   - run markdown to HTML
   - build the page template

Cost: typically 50-200 ms per render.
```

We pay this **once per cache-version**. The cache is hit billions
of times.

### 13.4 What about CDN?

The CDN holds rendered HTML too, keyed by URL. The URL includes
the question ID but **not the version**. So how does the CDN know
when to invalidate?

```text
Cache-Control: public, max-age=300, stale-while-revalidate=60
```

The CDN caches for 5 minutes; on update, the next request after
TTL expires re-fetches.

For **must-update-immediately** changes (mod actions, deletions),
the CDN supports purge APIs — call `cdn.purge(url)` after the
mutation.

## Chapter 14 — Step 3: Deep dive — votes

### 14.1 The vote write path

```python
def vote(user_id, post_id, value):
    # Atomically insert or update.
    db.execute("""
        INSERT INTO votes (user_id, post_id, value)
        VALUES (?, ?, ?)
        ON CONFLICT (user_id, post_id) DO UPDATE
        SET value = EXCLUDED.value
    """, user_id, post_id, value)

    # Emit a vote_event.
    kafka.send("vote_events", {
        "user_id": user_id,
        "post_id": post_id,
        "value": value,
        "ts": now()
    })

    # Bump question version for page-cache invalidation.
    bump_version_for_post(post_id)
```

**Three steps**:
1. Atomic upsert handles "user changes their vote."
2. Emit event for downstream consumers (reputation, etc.).
3. Bump version for cache invalidation.

### 14.2 The vote count

`questions.vote_count` is denormalized:

```python
# Aggregator consumer:
def on_vote_event(event):
    delta = event.value - previous_value_for(event.user_id, event.post_id) or 0
    db.execute("UPDATE questions SET vote_count = vote_count + ? "
               "WHERE question_id = ?", delta, event.post_id)
```

**Eventually consistent.** The vote_count lags by ~seconds; users
see their own vote reflected immediately via cache invalidation,
but a "global" vote count might be slightly off.

### 14.3 Why denormalized vote count

Computing the exact vote count on every page load means:
- `SELECT SUM(value) FROM votes WHERE post_id = ?`

For popular questions, this is millions of rows. Doing it on every
render is impractical. Denormalize; update via event stream;
recompute periodically from votes table as a safety net.

## Chapter 15 — Step 3: Deep dive — reputation as a Kafka consumer

The LLD's Observer becomes a Kafka consumer:

```python
def reputation_consumer():
    for event in kafka.consume("vote_events"):
        rule = {
            ("question", +1): +10,
            ("question", -1): -2,
            ("answer", +1): +10,
            ("answer", -1): -2,
        }
        post = lookup_post(event.post_id)
        author = post.author_id
        delta = rule[(post.type, event.value)]
        db.execute("UPDATE users SET reputation = reputation + ? "
                   "WHERE user_id = ?", delta, author)
```

### 15.1 Replayability

Because reputation is **derived** from the event log, we can
recompute it from scratch:

```text
reset reputation table; replay all vote_events; final state matches.
```

This is **the** advantage of the event-driven approach. If the
reputation worker has a bug, we fix it, reset, replay. No data
loss; no drift.

### 15.2 Idempotency

Kafka delivers at-least-once. A vote_event might be processed
twice. We must dedup:

```python
# Use event_id as idempotency key in a Redis set.
def reputation_consumer():
    for event in kafka.consume("vote_events"):
        if redis.set_with_ttl(f"rep:processed:{event.event_id}", "1",
                              ttl=24h, nx_only=True) is False:
            continue  # already processed
        apply_reputation(event)
```

`NX` only sets if the key didn't exist. If it returned false, we
already processed this event.

## Chapter 16 — Step 3: Deep dive — search

Stack Overflow's search is a first-class feature — finding old
answers is most of the product value.

### 16.1 The CDC pipeline

```text
1. Post inserted / updated / deleted.
2. CDC event on Kafka.
3. Search-indexer consumer reads event, updates ES.
4. ES indexes the post; users see it in search within seconds.
```

ES handles BM25 ranking, faceted filters (tags, dates), etc. See
the Search Engine book for the full architecture.

### 16.2 Re-indexing

Periodically (e.g., monthly), we **rebuild the ES index** from
scratch by replaying all post events. This catches any drift and
lets us upgrade the analyzer config.

## Chapter 17 — Step 3: Deep dive — moderation

User-generated content needs moderation:
- Spam
- Off-topic
- Personal attacks
- Duplicate questions

### 17.1 The pipeline

```text
1. Post created.
2. CDC event → Kafka.
3. Moderation worker reads event; runs ML classifier
   (toxicity, spam likelihood, off-topic).
4. High confidence spam → auto-delete or hide.
5. Gray area → flag for human moderator review.
6. Low confidence → take no action.
```

### 17.2 Why on the side path

Moderation must not block posting. Users want their post visible
immediately. Moderation runs **asynchronously**; if a problem is
detected, the post is hidden or removed afterward.

Edge cases: extremely high-confidence spam (e.g., known spam
account) can be blocked synchronously — but that's a fast lookup
in a blocklist, not full ML.

## Chapter 18 — Step 4: Wrap up

### 18.1 At 10× scale

10× page views = 2B/day = 50K req/sec peak. CDN absorbs almost all;
origin sees ~25K/sec. Sharded DB + Redis handle linearly.

### 18.2 At 100× scale

The pressure shifts to ES (indexing 10× more posts) and to
moderation (10× content to classify). Both scale with more
workers + GPU inference clusters.

### 18.3 Failure modes

| Failure | Mitigation |
|---|---|
| Redis page cache down | Falls back to render service; latency spikes; rate-limit at LB |
| ES cluster down | Search degraded; "browse by tag" still works |
| Vote-event consumer behind | `vote_count` lags; truth is in votes table; consumer catches up |
| Spam wave | Auto-flag throttle; manual moderator review |
| Reputation worker bug | Replay from event log; recompute |
| Sharded DB primary down | Affected questions paused for writes; reads from replicas |

### 18.4 What's out of scope

- **Real-time push** (someone-just-answered websocket).
- **Code execution / preview** on server.
- **Heavy personalization.**

### 18.5 Trade-off summary

| Choice | Take | Pay |
|---|---|---|
| Page-render cache by version | Massive read scale | Cache invalidation on edits |
| Denormalized vote count | Fast reads | Lag of seconds; recomputable |
| Vote uniqueness via PK | Trivially correct | One row per (user, post) |
| Reputation via Kafka consumer | Replayable, fixable | Async; brief lag visible |
| CDC → ES for search | Decoupled, scalable | Pipeline to operate |
| Async moderation | Posts immediate | Bad content briefly visible |
