# Q&A Platform (Stack Overflow)

The repo's StackOverflow design has the entities right: `Question`, `Answer`,
`Comment`, `Vote`, `Tag`, with Observer-driven reputation and pluggable search.
The scale-up question is interesting because Stack Overflow is famously
**read-heavy and cache-friendly**: the same questions get read millions of
times, while votes and answers trickle in. This chapter is a tour of how to
make a read-mostly community platform fast, fair, and trustworthy at scale.

## Step 1 — Scope and back-of-envelope

### Functional requirements

- **Post / edit** questions and answers.
- **Vote** up/down on posts; one vote per user per post.
- **Comment** on posts.
- **Tag** questions; browse by tag.
- **Search** by keyword, tag, or user.
- **Accept** an answer (by question's author).
- **Reputation** changes from votes / accepts.

### Non-functional

- **Read-heavy** (~100:1 read:write). Cache everywhere.
- **Eventually consistent** is fine for vote counts and reputation; a vote
  showing up 200 ms late is invisible to users.
- **Strong on writes per (user, post)** — no double votes.
- **Search** is a first-class feature, not a checkbox.
- **Spam and abuse** management is real and ongoing.

### Back-of-envelope

| Quantity | Estimate |
|---|---|
| Registered users | 50M; ~10M MAU |
| Posts | 50M questions + 80M answers + 300M comments |
| Vote events / day | 5M |
| Page views / day | 200M (cacheable from CDN) |
| New posts / day | 50K questions, 100K answers, 200K comments |
| Storage | a few TB; tractable on one sharded SQL cluster |
| Peak read QPS | ~5K to origin (cache absorbs the rest) |

The system is *small* for HLD standards in QPS — the interesting questions
are about **content quality, ranking, and consistency** rather than raw scale.

## Step 2 — High-level design

<pre class="diagram">
                       ┌─────┐    ┌─────────┐
   client ────────────▶│ CDN │ ─▶ │ Edge LB │
                       └─────┘    └────┬────┘
                                       │
                          ┌────────────┴──────────────┐
                          │                            │
                          ▼                            ▼
                  ┌──────────────┐            ┌──────────────────┐
                  │ Read tier    │            │ Write tier (post,│
                  │ (rendered    │            │  vote, comment)  │
                  │  page cache, │            └────────┬─────────┘
                  │  Redis)      │                     │
                  └──────┬───────┘                     │
                         │ miss                        ▼
                         ▼                     ┌───────────────┐
                  ┌──────────────┐             │ Posts DB      │
                  │ App tier     │ ◀───────────│ (sharded by   │
                  │ (Node/Rails) │             │  question_id) │
                  └──────┬───────┘             └───────┬───────┘
                         │                             │ CDC
                         ▼                             ▼
                  ┌──────────────┐             ┌───────────────┐
                  │ ES (search)  │ ◀───────────│ Kafka         │
                  └──────────────┘             └───────────────┘
                                                       │
                                                       ▼
                                               ┌───────────────┐
                                               │ Reputation,   │
                                               │ moderation,   │
                                               │ feed workers  │
                                               └───────────────┘
</pre>

### API contract

```text
POST   /questions             { title, body, tags[] }
POST   /questions/{id}/answers { body }
POST   /comments              { parent_type, parent_id, body }
POST   /votes                 { post_id, value: +1|-1 }      idempotent

GET    /questions/{id}        → question + answers + comments + vote counts
GET    /questions?tag=X&sort=newest|votes&page=...
GET    /search?q=...&tag=...
```

### Data model

```text
questions
  question_id PK,  user_id, title, body, vote_count, answer_count, accepted_answer_id NULL,
  created_at, updated_at, last_activity_at,  status (open/closed/locked)
  sharded by question_id

answers
  answer_id PK, question_id, user_id, body, vote_count, is_accepted, created_at
  sharded by question_id   ◀── colocated with their question

comments
  comment_id PK, parent_type, parent_id, user_id, body, created_at
  sharded by question_id (root)

votes                                   (one row per (user, post))
  user_id, post_id, value (+1|-1), created_at
  PK (user_id, post_id)
  sharded by user_id

tags
  tag_name PK, description, count

question_tags  (many-to-many)
  question_id, tag_name
  sharded by question_id

users
  user_id PK, name, reputation, email_hash, ...
  reputation is mostly read; updated by an async worker
```

Sharding posts and their answers/comments by `question_id` means rendering a
question page is a single-shard read. Votes shard by user (because the most
common access pattern is "show me my recent votes"). Cross-shard joins are
avoided by **denormalizing** vote counts onto the post row.

## Step 3 — Deep dive

### 3a — The page-render cache: how reads disappear

The classic Stack Overflow trick: **the question page is a static HTML
fragment** keyed by `(question_id, version)`. The version bumps on any write
that affects the page (new answer, accepted answer, edit, vote). CDN +
edge Redis serve it billions of times for one origin render.

```text
key:  page:q:{question_id}:v:{version}
ttl:  long (until version bumps)
```

The render itself is expensive (HTML, syntax highlighting, related questions),
which is why we don't want to do it per request.

**Invalidating** is simple: an event from the write tier (or CDC) bumps the
version; the next request misses the cache and re-renders. Old cached versions
expire on their own TTL.

### 3b — Voting: one per user, eventually accurate counts

Each vote is two writes:

1. An **idempotent row** in `votes(user_id, post_id, value)`.
2. An **async aggregate** update to `posts.vote_count`.

The first ensures one user, one vote — the `(user_id, post_id)` PK rejects
duplicates. The second is the visible count; it can lag by seconds.

```sql
INSERT INTO votes(user_id, post_id, value)
VALUES (:u, :p, :v)
ON CONFLICT (user_id, post_id) DO UPDATE SET value = :v;
-- then emit a `vote_changed(post_id, delta)` event to Kafka
```

A consumer reads `vote_changed` events and increments/decrements the post's
`vote_count`. Slight staleness is invisible; the **row of truth** is the
votes table.

### 3c — Reputation: an Observer at scale

The repo uses an in-process Observer (`ReputationManager`) to credit reputation
on vote events. At scale that becomes a Kafka consumer:

```text
vote_changed   ─▶ reputation worker ─▶ user.reputation += rule(value, post_type)
answer_accepted ─▶ reputation worker ─▶ author += 15
```

Reputation is **derived**, not authoritative. If we ever doubt the running
number, we can **replay** the event log from genesis and recompute. That
property — replayability — is why the events live on Kafka, not behind a
direct call.

### 3d — Search

Full-text search of questions, answers, and comments goes to **Elasticsearch**
(see the Search Engine chapter). The write path:

```text
post insert ─▶ Kafka (CDC) ─▶ ES indexer ─▶ ES shards
```

Near-real-time freshness is enough; nobody refreshes Stack Overflow expecting
a new post to be searchable in 100 ms. A few seconds of lag is fine.

The query path goes through the app tier, which:

- Tokenizes the user's query.
- Calls ES with filters (tags, status).
- Hydrates each hit (title, snippet, vote count) from Redis / DB.

### 3e — Tag taxonomy

Tags are a many-to-many relationship with a few interview-worthy details:

- **Counting** "how many questions have this tag" needs to be cheap (it's on
  every tag page). Maintain `tag.count` denormalized; update via the same
  CDC pattern.
- **Synonyms** ("js" → "javascript") are resolved at index/query time; canonical
  tag stored on the question.
- **Trending tags** are a stream-processing problem (rolling counts).

### 3f — Ranking the homepage / question list

Showing "interesting" questions is a small ML problem in itself, but the
classic baseline is a **time-decayed score**:

```
score = (votes - 1)^a / (age_in_hours + 2)^b
```

(Hacker News's formula in slightly different form.) `a` and `b` are tuned;
the answer freshens itself as time passes.

Implemented as a precomputed feed: a worker reads `vote_changed` and
`new_post` events, updates a sorted set per (tag, time-bucket), evicts old
entries. Read path is `ZRANGE` from Redis — O(K) for K results.

### 3g — Moderation, abuse, and spam

Real Q&A platforms spend serious engineering on moderation:

- **Per-user rate limits** on posts and votes (basic throttling).
- **Auto-flag pipeline** scoring new content for spam likelihood (model
  served via async classifier; high-confidence spam soft-deleted; gray-zone
  goes to a queue for human review).
- **Vote integrity** detection (rings of accounts voting in lockstep). Look
  for graph patterns over vote_events.
- **Audit log** of moderator actions — append-only, queryable.

None of this is on the critical path of reading a question. The point is to
**push policy work to async consumers** of the same event stream the rest of
the system already produces.

### 3h — Why read-mostly is a luxury

Compared to ride sharing or booking, this system is *easy*:

- No strict consistency at scale.
- No financial side effects per request.
- Reads dominate by 100:1, and the data is highly cacheable.

The lesson generalizes: when you can name "this is a read-mostly,
eventually-consistent system" up front, you unlock the simplest possible
architecture. Many "interview" answers fail because the candidate fails to
diagnose this — they reach for distributed transactions on a system that
shouldn't have any.

## Step 4 — Wrap up

### Bottleneck at 10× scale

10× page views → 2B/day. CDN absorbs. The pressure shifts to:

- **ES indexing keeping up** with write rate. Shard appropriately; tune
  refresh interval.
- **Renderer compute** when many questions go stale at once (e.g., a tag's
  description changes and 10K pages bump version). Throttle re-renders.
- **Moderation queues** under coordinated abuse — auto-block patterns;
  human review capacity is finite.

### Failure modes

| Failure | Mitigation |
|---|---|
| Redis down | Page render falls back to DB; latency rises; rate-limit at the LB |
| ES cluster down | Search returns a degraded "browse by tag" mode |
| Vote-event consumer behind | `vote_count` lags; truth is in `votes` table; consumer catches up |
| Spam wave | Auto-flag throttle; manual moderator review |
| Reputation worker bug | Replay from event log; recompute |

### What's out of scope

- **Real-time push** of new answers ("someone just answered your question"
  websocket) — sure, but a separate fan-out service.
- **Code execution / syntax highlight** on the server — done by a per-language
  highlighter; doesn't change the architecture.
- **Per-user feed personalization beyond tag follows.**

### Trade-off summary

| Choice | Take | Pay |
|---|---|---|
| Page-render cache by `(question_id, version)` | Massive read scale | Cache invalidation on edits |
| Idempotent votes + async count aggregation | One vote per user; fast UI | Slight count lag |
| Reputation derived from event log | Replayable, fixable | A consumer to operate |
| ES via CDC | Decoupled search | Pipeline to monitor |
| Shard posts by question_id | Question page = 1 shard | Hot tags hit many shards |

<div class="revision" markdown="1">

**Revision card — Q&A Platform**

- **Read-heavy, eventually consistent.** Cache everything that renders the
  page; CDN absorbs traffic.
- **Votes:** idempotent row per `(user, post)` is the truth; `vote_count` is
  a denormalized aggregate updated asynchronously.
- **Reputation = derived state** from a Kafka event log. Replayable.
- **Search via ES**, fed by CDC; near-real-time is good enough.
- **Shard posts by `question_id`** so a question page is one shard.
- **Moderation lives on the event stream**, not on the write path.

</div>
