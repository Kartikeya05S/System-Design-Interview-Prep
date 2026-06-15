# Part IV — Operations

## Chapter 20 — Failure modes in detail

### 20.1 Fan-out worker backlog

**Scenario.** A major event (an Oscar moment) triggers a posting
spike — 50K posts in 2 minutes. Each post fans out to thousands of
followers. The fan-out worker queue grows to 100M pending
operations.

**Detection.** Per-topic Kafka consumer lag rises; alert at >1
minute lag.

**Mitigation:**
1. **Scale out fan-out workers**. They're stateless; spin up more
   instances.
2. **Pacing**. Workers batch writes to Redis (one pipeline per N
   followers); reduce per-operation latency.
3. **Drop priority on bulk fan-outs** if needed — but for posts,
   this is bad UX, so usually we just scale.

**Worst case.** Followers see new posts with 5–10 minute delay
during the spike. Acceptable degrade; users don't notice unless
they're refreshing constantly.

### 20.2 Redis timeline-cache cluster outage

**Scenario.** The Redis cluster holding `feed:{user_id}` caches
fails over. Some shards are unreachable for 30 s.

**Detection.** Cache get error rate spikes.

**Mitigation:**
1. **Fall back to pure pull**. The feed service computes the
   timeline by reading the user's followees' recent posts from
   the post store directly. Slower (50ms → 500ms) but works.
2. **Per-pod local cache** absorbs popular timeline reads — most
   active users hit a recent cache.
3. **Rebuild on recovery**. As Redis comes back, the next post
   from a normal user repopulates the cache.

**Worst case.** Feed loads in 500ms instead of 50ms for ~30s.
Users notice but it's not broken.

### 20.3 Ranker service down

**Scenario.** The ML ranker service is offline (model server
crashed during a deploy).

**Detection.** Inference latency rises; some requests timeout.

**Mitigation:**
1. **Fallback to recency-only ranking** in the feed service.
2. **Personalization disabled** temporarily; feeds load with chronological order.
3. **Quality alerts** — engagement metrics drop; team paged.

**Worst case.** Feeds are less personalized for an hour. Some
users see less-relevant content; CTR drops; the product team
notices but the system isn't broken.

### 20.4 The viral spike

**Scenario.** A normal user (under celebrity threshold) suddenly
gets 1M new followers in an hour (PR moment, surprise hit). Their
fan-out becomes a write storm.

**Detection.** Per-user post-publish latency rises; per-author
metrics alert.

**Mitigation:**
1. **Dynamic promotion to celebrity tier.** Once a user crosses
   some metric (recent follower growth + total followers), the
   fan-out service flips them to celebrity mode.
2. **For the in-flight post**, finish the fanout asynchronously
   over time (no longer urgent — followers will pull on next
   feed open).

This is **the right reason** to have dynamic thresholds, not just
static ones.

## Chapter 21 — Monitoring

### 21.1 Golden signals (per region)

| Signal | Threshold |
|---|---|
| Feed-open latency p99 | < 200 ms |
| Post-publish latency p99 | < 500 ms |
| Fan-out worker lag | < 30 s |
| Redis hit rate (timeline cache) | > 90% |
| Ranker inference p99 | < 50 ms |

### 21.2 Product-level metrics

| Metric | Why |
|---|---|
| Feed CTR (clicks / impressions) | Health of the ranker |
| Time spent in feed | UX quality |
| Average posts shown per feed open | Cache efficiency |
| % users who hit "pull tier" (have celebrity follows) | Tuning the threshold |
| % stale posts in feed (older than 24h) | Cache freshness |

### 21.3 Per-author dashboards

For top-1000 authors (potential celebrities):

- Follower count + growth rate
- Posts per day
- Fan-out latency for their posts
- Pull-tier read rate (how often each post is pulled)

Helps detect "this user is becoming a celebrity; promote them."

## Chapter 22 — Capacity planning

### 22.1 Scale drivers

| Component | Driver | When to scale |
|---|---|---|
| Feed service pods | Feed-open QPS | CPU > 60% |
| Fan-out workers | Posts/sec × avg fan-out | Kafka lag rising |
| Redis timeline cache | Cache memory + ops/sec | Memory > 70% |
| Post store | Posts × retention | Storage > 60% per shard |
| Ranker service | Inference QPS | p99 inference latency > 50ms |
| Hydration cache | Post-read QPS | Memory > 70% |

### 22.2 Cost

At 200M DAU:

| Component | $/month |
|---|---|
| Feed service pods | ~$30K |
| Fan-out workers + Kafka | ~$20K |
| Redis timeline cache (20 r5.4xlarge) | ~$50K |
| Post store (sharded Cassandra) | ~$80K |
| Ranker service (GPU inference) | ~$100K |
| Hydration cache | ~$20K |
| **Total** | **~$300K/month** |

At 6 billion feed reads/day, that's **$0.000017 per feed open**.
Negligible per-impression cost; the cost dominator is ML inference.

## Chapter 23 — Migration story

### 23.1 Going from pure-pull to hybrid push-pull

Phase 1: **Build the push tier alongside pull.** The fan-out service
writes to timeline caches but the feed service still reads
exclusively via pull.

Phase 2: **Dual-read.** The feed service reads from both push tier
(if available) and pull tier; compares; logs differences.

Phase 3: **Switch to push as the primary read path** for normal
users; pull remains for celebrities.

Phase 4: **Deprecate the pure-pull path** for normal users.

Total time: 2–3 months for the data-pipeline plumbing.

### 23.2 Tuning the celebrity threshold

Phase 1: Set a static threshold (e.g., 10K followers).

Phase 2: Observe per-user fan-out latency; identify users where
push is expensive.

Phase 3: Move to **dynamic threshold** based on metrics
(`followers > X` OR `recent_follower_growth > Y`).

Phase 4: A/B test threshold values; pick what optimizes for
read latency × write cost.

# Part V — Comparison and Revision

## Chapter 24 — How real systems are built

### 24.1 Twitter / X

Public details:
- **Hybrid push-pull**, with the threshold historically around
  100K followers.
- **Redis timeline cache** capped at the last ~800 tweets per user.
- **Snowflake IDs** (Twitter invented this) for tweets.
- **Heron / Storm** (their stream processor) for fan-out events.
- **HBase** for the historical tweet store.

The architecture in this book is, essentially, Twitter's.

### 24.2 Instagram

- **Hybrid feed with ranker.** Their "ranker" is heavy ML.
- **Reels feed is separate** from the photo feed (different data
  shapes).
- **Per-region clusters** with eventual replication.

### 24.3 Facebook News Feed

- **Aggressively personalized** — recency is one of dozens of
  signals.
- **News Feed ranker** is a substantial ML system in itself.
- **Edge Rank** (their algorithm name) blended affinity, content
  type, recency.
- **Multi-modal content** (text, photo, video, link previews).

### 24.4 LinkedIn

- **Activity feed** is similar to Twitter but with longer-form
  content.
- **Galene** (their search/ranking infrastructure) powers the
  feed ranker.
- **Voldemort** (their KV store) for the social-graph layer.

### 24.5 What the patterns reveal

Across all four:

- **Hybrid push-pull is universal** for feeds with heavy-tailed
  follower distributions.
- **Per-user timeline caches in Redis-like stores** are universal.
- **ML ranking is the central product feature**, not optional.
- **Cap on cached posts per user** (Twitter's 800; Instagram's
  similar) is universal.

## Chapter 25 — Interview cheat sheet

A 45-minute answer:

### Minutes 0–5: clarify
- "Follow users → see their posts in a feed; chronological with
  optional ranking."
- "Read-heavy 140:1; sub-200ms feed-open latency; eventually
  consistent OK."
- "Scale: 700K feed reads/sec, 5K posts/sec, heavy-tailed
  follower distribution."

### Minutes 5–10: back-of-envelope
- "Compute read:write ratio = 140:1."
- "Median user follows 200; top 0.01% has 10M+ followers."
- "Timeline caches total 2.5 TB; posts 180 GB/year."

### Minutes 10–25: high-level design
- Draw: post → post service → post store + fan-out service →
  per-follower timeline cache.
- Feed read: timeline cache + celebrity pulls → ranker → top-N.
- Hybrid push-pull with celebrity threshold.

### Minutes 25–40: deep dives
- **Push vs pull**, with the threshold and the hybrid argument.
- **Read path** with cursor pagination + hydration.
- **Fan-out via Kafka** for async writes.
- **Ranker** as a separate stateless service.
- **Fallback** to recency when ranker is down.

### Minutes 40–45: wrap up
- 10× scale → more shards.
- 100× scale → per-region clusters; threshold drops.
- Failure modes: fan-out backlog → posts delay; ranker down →
  recency fallback; Redis cache down → pure pull.
- Out of scope: ads, DMs, search.

### What earns "great" vs "good"
- **Naming the celebrity threshold explicitly** and tying it to
  the write-amplification math.
- **Async fan-out via Kafka**, not synchronous.
- **Hydration as a separate batched cache lookup**.
- **Recency-fallback** for ranker outage.
- **Dynamic threshold promotion** for viral users.

## Chapter 26 — Revision card

<div class="revision" markdown="1">

**Revision card — News Feed**

**Three numbers**
- 700K feed reads/sec, 5K posts/sec → 140:1 read:write ratio.
- 200M users, median follows 200, top 0.01% has 10M-100M
  followers (heavy tail).
- 2.5 TB total timeline cache; 800 post_ids per user.

**LLD (in-process)**
- 4 entities: User, Post, Follow, RankingStrategy.
- **Strategy** pattern for ranking (recency, blended, ML).
- `postsByUser` inverse index → O(1) "posts by author".
- `CopyOnWriteArrayList` for the per-author post list.

**HLD architecture**
- **Hybrid push-pull.** Push for normal users; pull for
  celebrities (threshold ~10K followers).
- **Push tier**: per-follower `feed:{user_id}` ZSET in Redis,
  capped at last 800 post_ids.
- **Pull tier**: per-author `posts:{user_id}` ZSET in Redis,
  capped at last 500 post_ids.
- **Fan-out async via Kafka** — POST returns 201 immediately.
- **Feed open**: read push tier + pull from celebrities +
  rank + hydrate top 20.
- **Ranker** is a separate stateless service running an ML model;
  fallback to recency on failure.

**Data**
- `posts` sharded by `author_id`.
- `follows` in two views (forward sharded by follower, reverse by
  followee) for cheap fan-out and feed reads.
- `timeline_cache:{user_id}` in Redis ZSET.
- `posts:{user_id}` in Redis ZSET.
- `followees:{user_id}` in Redis SET.

**Failure modes**
- Fan-out lag → posts appear with delay.
- Redis timeline cache down → fall back to pure pull (slower).
- Ranker down → fall back to chronological.
- Viral user → dynamically promote to celebrity mode.

**Trade-off summary**
1. Hybrid push-pull → best of both worlds.
2. Async fan-out via Kafka → fast write latency.
3. Per-follower cache → O(1) feed open.
4. Author-recent cache → cheap celebrity pulls.
5. Separate hydration → cache misses don't break the feed.
6. ML ranker → personalized but with fallback.

</div>

## Chapter 27 — Elevator pitch

> *"User posts → POST returns 201 → an async fan-out worker
> pushes the post_id into each follower's Redis timeline cache,
> capped at the last 800. For celebrities (10K+ followers), we
> skip fan-out and let readers pull at feed open. Feed open
> reads the user's timeline cache + the recent posts of
> celebrities they follow + merges + ranks via an ML scorer +
> hydrates the top 20 post bodies from cache. Recency fallback
> if the ranker is down; pure-pull fallback if the cache is
> down."*

Recite that — the design is covered.
