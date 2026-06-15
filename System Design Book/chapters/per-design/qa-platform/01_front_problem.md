<div class="title-page">
<div class="title">Q&A Platform</div>
<div class="subtitle">A Complete System Design — LLD to Production HLD (Stack Overflow / Quora)</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

A Q&A platform — Stack Overflow, Quora, Reddit — is the canonical
**read-heavy community platform** of the modern internet. The
content is user-generated; the read-to-write ratio is famously
~100:1; the design hinges on caching the rendered page so the
origin sees almost no traffic.

This book takes a Q&A platform from the repo's LLD
(`Design StackOverflow/` with Observer-driven reputation and
pluggable search) to the production architecture serving billions
of page views per day.

Two ladders:

- **The LLD ladder.** Users, Questions, Answers, Comments, Votes,
  Tags, Reputation; Observer for reputation changes; Strategy for
  search.
- **The HLD ladder.** CDN-fronted page-render cache by
  (question_id, version); sharded SQL by question_id; CDC stream
  to Elasticsearch for search; reputation as a Kafka consumer of
  vote events; moderation pipeline on the same stream.

Alex Xu's 4-step framework for the HLD half.

# Part I — The Problem

## Chapter 1 — What a Q&A platform actually does

The user lands on Stack Overflow:

```text
1. Searches for "how do I parse JSON in Java".
2. Finds a question; opens it.
3. Reads the top answer (sorted by votes).
4. Votes it up.
5. Maybe leaves a comment.
6. Moves on.
```

Most days, the user only reads. Posting is rare; reading is
constant. The architecture is dominated by **making reads cheap**.

### The numbers tell the story

```text
DAU                    = 10M (active readers)
posters per day        = 200K (2% of DAU)
questions / day        = 50K
answers / day          = 100K
comments / day         = 300K
votes / day            = 5M
page views / day       = 200M
```

**Read:write ≈ 100:1.** Page views dwarf posts. This shapes every
design choice.

### The hard parts

- **The question page is read millions of times** — must be cheap
  to serve. Cached as **rendered HTML**, not just data.
- **Vote integrity** — one user, one vote per post. Counts are
  visible to all users immediately.
- **Reputation is derived** from votes — must be replayable,
  fixable.
- **Search is first-class** — finding old answers is most of the
  product value.
- **Moderation** is unavoidable at scale.

### Where Q&A lives

```text
                          READ PATH
                          ─────────
   user ─▶ CDN ─▶ ┌──────────────────┐ ─▶ ┌──────────────┐
                  │ Page-render cache │    │ App tier     │
                  │ (per question +   │    │ (renders     │
                  │  version)         │    │  HTML)       │
                  └──────────────────┘    └──────┬───────┘
                                                  │ miss
                                                  ▼
                                         ┌────────────────┐
                                         │ Posts DB       │
                                         │ (sharded by    │
                                         │  question_id)  │
                                         └────────────────┘

                          WRITE PATH
                          ──────────
   user ─▶ Post/vote API ─▶ Posts DB ─▶ CDC ─▶ Kafka
                                                   │
                              ┌────────────────────┼───────────┐
                              ▼                    ▼           ▼
                       Reputation worker   Search indexer  Moderation
                       (Kafka consumer)    (ES updater)    pipeline
```

**Reading the diagram.** Two paths:

- **Read path (top):** CDN absorbs the head of the distribution
  (popular questions). Misses go to the app tier, which checks the
  page-render cache (HTML by `(question_id, version)`). Misses
  there hit the DB to read and re-render.
- **Write path (bottom):** Posts and votes go to the DB. CDC
  emits events on Kafka; downstream consumers update reputation,
  search index, run moderation.

The asymmetry — massive read traffic vs modest writes — is the
design's structural choice.

## Chapter 2 — Clarifying requirements (Alex Xu, Step 1)

### Functional requirements

**Must-have**
- **Post** questions / answers / comments.
- **Vote** on posts (up / down); one vote per user per post.
- **Tag** questions; browse by tag.
- **Search** by keyword + filters.
- **Accept** an answer (by question's author).
- **Reputation** changes from votes / accepts.

**Should-have**
- **User profiles** with activity history.
- **Notifications** when your answer gets voted / commented.
- **Mod tools** (close, delete, flag).

**Out of scope**
- **Real-time push** (someone-just-answered) — separate fan-out service.
- **Server-side syntax highlighting / preview** — client-side.
- **Per-user feed personalization beyond tag follows.**

### Non-functional requirements

| Quality | Target |
|---|---|
| **Read latency p99** | < 100 ms (mostly cached) |
| **Write latency p99** | < 500 ms |
| **Read availability** | 99.99% |
| **Write availability** | 99.9% |
| **Consistency** | Eventual on counts; strong on vote uniqueness |
| **Read QPS** | ~5K to origin (cache absorbs the rest of 200M/day) |

Two dominant qualities:

> *"This is a read-heavy, eventually-consistent community
> platform; cache the rendered page; derive reputation from a
> replayable event log."*

Memorize: **read-heavy, eventually-consistent, cached-render,
derived-reputation**.

### Assumptions

1. **Identity** is upstream.
2. **A question** has an author, title, body, tags, status (open
   / closed / locked).
3. **An answer** belongs to one question; can be marked accepted.
4. **A comment** is short; belongs to question or answer.
5. **Votes** are immutable in effect (changing your vote is a
   delete + insert).

### Out of scope

| Excluded | Why |
|---|---|
| Real-time push | Separate fan-out service |
| Multi-tenant org permissions | Stack Overflow for Teams is separate |
| Bot framework | Different product |
| Server-side syntax highlight | Client-side |

## Chapter 3 — Back-of-envelope estimation

### The first number: page views

```text
page views / day = 200M
average / sec    ≈ 2,300/sec
peak (×10)       → 25,000/sec
CDN hit rate     = 90%
origin QPS       ≈ 2,500/sec peak
```

**~2,500 reads/sec at origin**. Manageable with the page-render
cache.

### The second number: writes

```text
new posts (q + a + c) / day = 450K
average / sec               ≈ 5/sec
peak                        → 50/sec
votes / day                 = 5M ≈ 60/sec; peak 200/sec
```

**~250 writes/sec at peak.** Trivial for any modern DB.

### The third number: storage

```text
existing posts            = 50M questions + 80M answers +
                            300M comments = ~450M posts
avg post size             = ~1 KB
posts storage              ≈ 450 GB
total with indexes / votes ≈ ~2 TB
```

**~2 TB total.** Tractable on a single sharded SQL cluster.

### The fourth number: cache memory

```text
page-render cache for top 100K hot questions:
   100K × ~50 KB per rendered page = ~5 GB

per-pair vote cache:
   active votes × 1 KB ≈ trivial

reputation cache:
   active users × 50 B ≈ minimal
```

**~5 GB cache memory** dominated by the rendered pages.

## Chapter 4 — One sentence

> *"We're building a Q&A platform: read-heavy with 100:1 ratio;
> CDN + page-render cache absorbs almost all reads; sharded SQL
> by question_id for the source of truth; vote integrity via
> unique (user_id, post_id) row; reputation derived from a
> Kafka event log of votes; search via CDC → Elasticsearch."*
