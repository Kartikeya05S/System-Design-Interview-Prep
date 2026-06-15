# Part IV — Operations

## Chapter 19 — Failure modes in detail

### 19.1 Redis page cache outage

**Scenario.** Page-render cache cluster fails over.

**Detection.** Cache miss rate spikes to ~100%.

**Mitigation:**
1. **Render service handles miss** — serves from DB; renders.
2. **Latency rises** from ~10ms (cached) to ~500ms (rendered).
3. **App tier auto-scales** to absorb the load.
4. **CDN absorbs popular questions**, dampens impact.

**Worst case.** 30 seconds of higher latency, no errors.

### 19.2 Vote-event consumer lag

**Scenario.** Reputation worker can't keep up with vote events.
Reputation lags by 10 minutes.

**Detection.** Per-consumer lag metric.

**Mitigation:**
1. **Scale out consumer**; partition the Kafka topic by user_id.
2. **User-visible impact**: their reputation shows the slightly
   old value for ~minutes.
3. **No data loss** — events are in Kafka; consumer catches up.

### 19.3 Spam wave

**Scenario.** Coordinated spam attack: 10K spammy questions in
30 minutes.

**Detection.** Moderation worker flag rate spikes; user-report
rate spikes.

**Mitigation:**
1. **Auto-flag throttle**: high-confidence ML auto-deletes.
2. **Account-level rate limits**: new accounts get strict
   per-hour caps.
3. **Manual moderator escalation**.
4. **Temporary IP block** on the source range.

### 19.4 Reputation worker bug

**Scenario.** Bug in reputation calculation accidentally awards
100× points instead of 10. Some users have inflated reputation.

**Mitigation:**
1. **Fix the bug**, deploy.
2. **Reset reputation table** to zero.
3. **Replay vote_events** from genesis (a few hours of compute).
4. **Final state is correct.**

This is the **payoff of derived state**. Bug fixes are
recoverable without permanent damage.

## Chapter 20 — Monitoring

### 20.1 Golden signals

| Signal | Threshold |
|---|---|
| Read p99 latency | < 100 ms |
| Write p99 latency | < 500 ms |
| CDN hit rate | > 90% |
| Page-cache hit rate | > 70% (of CDN misses) |
| Reputation worker lag | < 1 min |
| ES indexing lag | < 5 sec |

### 20.2 Per-question / per-user metrics

| Metric | Why |
|---|---|
| Top questions by views | Cache warming priority |
| Vote rate per post | Detect vote rings (abuse) |
| Posts per user per hour | Detect spam |
| Search QPS | Capacity planning |

## Chapter 21 — Capacity planning

### 21.1 Scale drivers

| Component | Driver | When to scale |
|---|---|---|
| App tier (render service) | Cache-miss QPS | CPU > 60% |
| Redis page cache | Memory + ops/sec | Memory > 70% |
| Posts DB shards | Storage + write rate | Storage > 60% |
| Kafka brokers | Event volume | Disk > 60% |
| ES cluster | Document count + query QPS | CPU > 60% |
| Reputation worker | Vote event rate | Lag > 1 min |

### 21.2 Cost

At 10M DAU, 200M page views/day:

| Component | $/month |
|---|---|
| CDN | ~$30K |
| App tier | ~$25K |
| Redis | ~$15K |
| Posts DB | ~$50K |
| ES cluster | ~$40K |
| Kafka cluster | ~$10K |
| **Total** | **~$170K/month** |

Per-page-view cost: **~$0.0000028**. Famously cheap economics.

# Part V — Comparison and Revision

## Chapter 22 — How real systems are built

### 22.1 Stack Overflow

The reference for tech Q&A:
- **Famously efficient infrastructure** — handles their traffic on
  a small number of servers.
- **SQL Server primary DB**; aggressive caching.
- **One question = one cached HTML fragment.**
- **Reputation derived from event log.**

### 22.2 Quora

- **Similar architecture** with personalization layer.
- **Strong ML for ranking** answers within a question.
- **Topic-based feeds.**

### 22.3 Reddit

- **Vote-based ranking** is central (sort by hot, new,
  controversial).
- **Threaded comments** — different rendering model.
- **Heavy reliance on memcached.**

### 22.4 What the patterns reveal

- **Page-render cache** is universal for read-heavy community
  sites.
- **Vote uniqueness via PK** is universal.
- **Reputation derived from event log** is universal.
- **Async moderation** is universal.

## Chapter 23 — Interview cheat sheet

A 45-minute answer:

### Minutes 0–5: clarify
- "Read-heavy 100:1; sub-100ms reads; eventually consistent."
- "Functional: post Q/A/C; vote; tag; search; reputation."
- "Scale: 200M page views/day; 60 votes/sec."

### Minutes 5–10: back-of-envelope
- "CDN absorbs 90%; cache absorbs 70% of remainder; origin sees
  ~2,500 reads/sec."
- "~2 TB storage; sharded SQL."

### Minutes 10–25: high-level design
- Draw: CDN → page-cache → render service → DB.
- Draw: write → DB → CDC → Kafka → reputation/search/moderation.
- Vote uniqueness via PK; reputation derived.

### Minutes 25–40: deep dives
- **Page-render cache by (question_id, version)**.
- **Vote uniqueness via composite PK**.
- **Reputation as a Kafka consumer** — replayable.
- **CDC → ES** for search.
- **Async moderation** on the event stream.

### Minutes 40–45: wrap up
- 10× scale → more shards.
- 100× scale → ES becomes the bottleneck; more consumers.
- Failures: cache down → render path; consumer lag → catches up;
  bug in reputation → replay.
- Out of scope: real-time push, code preview.

### What earns "great" vs "good"
- **Page-render cache** as the read-scaling trick.
- **Version-based cache invalidation**.
- **Derived reputation** from event log — replayable.
- **CDC pipeline** for downstream consumers.
- **Async moderation** instead of blocking posts.

## Chapter 24 — Revision card

<div class="revision" markdown="1">

**Revision card — Q&A Platform**

**Three numbers**
- 200M page views/day; 100:1 read:write.
- 2 TB total storage; sharded SQL.
- Cache hit rate 90% (CDN) + 70% (Redis).

**LLD**
- Post hierarchy: Question, Answer, Comment.
- **Vote uniqueness via `Map<userId, VoteType>`** (HLD: PK
  `(user_id, post_id)`).
- **Observer pattern** for reputation.
- **Strategy** for search (Keyword, Tag, User).

**HLD architecture**
- **CDN → Redis page cache → render service → sharded DB.**
- **Page render cached by `(question_id, version)`**; bump
  version on any change.
- **Vote** = atomic INSERT...ON CONFLICT (PK uniqueness).
- **Vote count** denormalized; updated by Kafka consumer.
- **Reputation** = Kafka consumer of vote events; idempotent
  via event_id dedup; **replayable** from genesis.
- **Search** via CDC → Elasticsearch.
- **Moderation** as a Kafka consumer on post events.

**Failure modes**
- Redis cache down → fall back to render service.
- ES down → degraded search; browse by tag works.
- Consumer lag → eventually consistent; catches up.
- Reputation bug → fix + replay.

**Trade-off summary**
1. Page-render cache → massive read scale.
2. Vote PK → automatic uniqueness.
3. Denormalized count → fast reads, slight lag.
4. Reputation derived → replayable, fixable.
5. CDC → ES → decoupled search.
6. Async moderation → posts immediate; quality eventual.

</div>

## Chapter 25 — Elevator pitch

> *"Read-heavy 100:1: CDN absorbs 90% of traffic; page-render
> cache (HTML by question_id+version) absorbs another 70% of
> the miss; render service serves the remainder. Writes go to
> sharded SQL with `(user_id, post_id)` PK on votes for
> uniqueness; vote count is denormalized and updated by a
> Kafka consumer. Reputation is derived from a Kafka event log
> of votes — replayable from genesis if buggy. Search via CDC
> to Elasticsearch; moderation as another Kafka consumer with
> async ML classification."*

Recite that — the design is covered.
