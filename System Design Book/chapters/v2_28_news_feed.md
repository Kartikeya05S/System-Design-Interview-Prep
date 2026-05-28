# News Feed (Twitter / Instagram)

A user opens the app; they see a personalized timeline of posts from
people they follow. The classic interview problem hidden inside is
**fan-out**: when Taylor Swift tweets to 95M followers, who does the
copying — and when? This chapter is the answer to the canonical
"design Twitter" question, and the cleanest possible example of the
**push vs pull** trade-off.

## Step 1 — Scope and back-of-envelope

### Functional requirements

- A user **follows** other users.
- Following users **post**; the user sees those posts in a **timeline**.
- Timeline is **sorted by recency** (modern apps mix in relevance; we'll
  cover both).
- Pagination — infinite scroll.
- Like, comment, share counts shown.

### Non-functional

- **Read-heavy**, dramatically — feed opens are 100× more frequent than
  posts.
- **Low p99 latency** on feed open (< 200 ms; the app feels broken
  otherwise).
- **Eventually consistent** is fine — a 2-second delay on a tweet
  appearing in a follower's feed is invisible.
- **Hot accounts** (celebrities, news orgs) dominate the math.

### Back-of-envelope

| Quantity | Estimate |
|---|---|
| Users | 500M; ~200M DAU |
| Posts / user / day (avg) | 0.5 |
| Total posts / day | 100M → **~1,200 /sec** average, ~5K peak |
| Feed opens / DAU / day | 30 |
| Total feed reads / day | **6B** → **70K /sec** average, ~200K peak |
| Avg followers / user | 200 |
| Top-1% user followers | 100K+ (celebrity) |
| 100 followers for "Taylor Swift" tier | 95M |

The ratio: **reads dominate writes by ~60×**. And the **celebrity tier**
is a separate beast — one post to 95M followers is essentially a
broadcast problem.

## Step 2 — High-level design

<pre class="diagram">
   user posts ─▶ Post service ──┐
                                  │
                                  ▼
                          ┌────────────────┐
                          │ Post DB        │
                          │ (sharded by    │
                          │  user_id)      │
                          └───────┬────────┘
                                  │ event
                                  ▼
                          ┌────────────────┐
                          │ Fan-out worker │   ───┐
                          │  (push tier)   │      │ pushes post_id into
                          └────────────────┘      │ each follower's
                                                   │ timeline cache
                                                   ▼
                                         ┌──────────────────┐
   user open ──▶ Timeline service ────▶ │ Timeline cache   │
                                         │ (Redis per user) │
                                         └────────┬─────────┘
                                                   │ pull on miss
                                                   ▼
                                              hydrate posts
</pre>

### API contract

```text
POST   /posts                     { text, media?, ts }
GET    /timeline?cursor=<opaque>  → { posts: [...], nextCursor }
POST   /follows                   { followee_user_id }
DELETE /follows/{followee_user_id}
```

### Data model

```text
posts
  post_id BIGINT PK (Snowflake, time-ordered)
  user_id, body, media_ref?, created_at, like_count (denormalized)
  sharded by user_id

follows
  follower_id, followee_id
  PK (follower_id, followee_id); secondary index on followee_id
  sharded by follower_id (forward) + replicated by followee_id (reverse)

timeline_cache             (Redis, per user)
  key:  feed:{user_id}
  val:  sorted list of (post_id, ts), capped at last 800
```

## Step 3 — Deep dive

### 3a — Push vs Pull (the famous trade-off)

When a user posts, two choices for getting it into followers' feeds:

| Model | When the work happens | Pros | Cons |
|---|---|---|---|
| **Push (fan-out on write)** | At post time: insert into each follower's feed | Feed reads are O(1) | Celebrity post → 95M writes |
| **Pull (fan-out on read)** | At read time: query all followee's recent posts and merge | Cheap posts | Feed reads do N-way merge |

Each one breaks at the extremes — push breaks on celebrities; pull breaks
on a user who follows 5000 people.

**The standard answer: hybrid.**

- For users with **< 10K followers**: push. Fan-out on write into each
  follower's `timeline_cache`.
- For users with **≥ 10K followers** ("celebrities"): pull. Their posts
  are stored in their own `posts` partition; the feed service merges
  them in on read.

The threshold (10K, 50K, depends on system) is the **knob** for the
trade-off. Twitter's old number was around 100K.

### 3b — The fan-out write path (for normal users)

```text
user posts
  → post_id assigned (Snowflake, time-ordered)
  → write post row
  → emit event: "post X by user Y, followers F"
  → fan-out workers consume the event:
       for each f in F:
           LPUSH feed:{f} (post_id, ts)
           LTRIM feed:{f} 0 799       (cap at 800)
```

Each follower's `timeline_cache` is a Redis list (or sorted set) capped
at the last few hundred entries. Older posts fall out — if the user
scrolls past the cache, the service does a lookup against `posts` shards.

200 followers × 1K posts/sec = 200K writes/sec for fan-out. Cassandra or
DynamoDB can absorb this; Redis fan-out is even faster when the working
set fits in memory.

### 3c — The read path (timeline open)

```text
GET /timeline:
  1. Read user's followee list (cached).
  2. Read `feed:{user_id}` from Redis (push tier — last ~800 post_ids).
  3. Identify the celebrities the user follows.
  4. For each celebrity, fetch their last K posts.
  5. Merge by ts; pick the top N for this page.
  6. Hydrate (load post body, likes, comments counts) from cache/DB.
  7. Return.
```

Step (4) is the trick: for a user following M celebrities, we do M
small queries — fast because celebrity posts are dense and indexed by
time. We're never doing 200-way merges; the push tier absorbed those.

### 3d — Ranking — recency vs relevance

Pure-recency timelines are simple but rare today. Modern feeds blend in
**relevance**:

```text
score(post) = w1 * recency
            + w2 * affinity(user, author)
            + w3 * engagement_signal(post)
            + w4 * content_match(user, post)
```

This becomes a small ML problem: a model trained on past click/dwell
data ranks the top-K candidate posts. The candidates come from the
push+pull stream; ranking happens *after* candidate generation.

Architecturally:

- **Candidate generator** = the push+pull system above (cheap, fan-out
  driven).
- **Ranker** = a stateless service that scores candidates with a model,
  using cached user features.

Most interview answers stop at the candidate generator. Going one step
into the ranking architecture is a stand-out signal.

### 3e — Caching

Every layer caches:

- **User followee list** in Redis (small, frequently read).
- **`timeline_cache`** in Redis (the push tier itself).
- **Post body** in Redis with TTL (hydration cache).
- **Counts** (likes, comments) in Redis, updated by a background
  aggregator. Stale by seconds — fine for display.

The DB sees only writes and a small fraction of reads (cache misses,
pagination beyond the cache window).

### 3f — Hot-author bursts

A celebrity tweets; **all** their followers want it within seconds.
Two design points:

- The celebrity's posts go in their **own partition** of `posts`. One
  hot partition with millions of reads/sec; mitigate with replication
  (followers can read any replica) and with the **CDN/edge cache** for
  the most recent posts (TTL ~30 sec).
- The hybrid pull happens at feed-open time, so the load is paced by
  user-open rate (~200K/sec peak), not by the broadcast rate.

### 3g — Follow / unfollow

A follow is two writes:

- `follows(follower, followee)` row.
- The forward index (followers list) on the follower's shard, and the
  reverse index (followees list) on the followee's shard (replicated
  for read locality).

Unfollow removes both rows but **does not retroactively clean** their
posts from the user's timeline cache — the cache will drift correct as
old posts age out. (Cleaning is expensive and the user only sees a
few seconds of "ghost" content from this user, which is acceptable.)

### 3h — Edge cases worth naming

- **Brand-new user**: empty timeline cache. The pull tier (celebs they
  follow + maybe popular accounts as a cold-start) populates the first
  open.
- **Private accounts**: a follow becomes a request; the followee
  approves; only then does fan-out happen.
- **Deleting a post**: emit a delete event; fan-out workers remove the
  post_id from caches. Slight inconsistency window — fine.

## Step 4 — Wrap up

### Bottleneck at 10× scale

10× DAU = 2B; feed reads ~700K/sec; fan-out writes ~50K/sec for normal
posts. The cache infra grows linearly; the bottleneck shifts to
**ranker compute** as feeds become ML-heavy. Mitigation: precompute
candidate scores, A/B-test cheaper rankers.

### Failure modes

| Failure | Mitigation |
|---|---|
| Fan-out worker behind | New posts appear late in feeds; eventually consistent; ops paged |
| Redis (timeline cache) outage | Fall back to pull from `posts` shards; latency spikes; degraded but live |
| Celebrity post spike | Read replicas for their partition; CDN edge cache 30s TTL |
| Counter drift (like counts) | Periodic full recount from event log |

### What's out of scope

- **Ads insertion** — a separate service that splices into the candidate
  set.
- **DMs** — a different system (the Chat chapter).
- **Live video / stories** — different storage and delivery models.

### Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Push for normal users | O(1) feed reads | N writes per post |
| Pull for celebrities | No 95M-row write storm | Read merges N celebs |
| Hybrid with threshold | Best of both | Threshold knob to tune |
| Capped timeline cache | Bounded memory | Older history falls back to DB |
| Eventually consistent counts | Cheap, fast | Counts wobble for seconds |
| Ranker after candidates | Decoupled compute, A/B-able | Two systems instead of one |

<div class="revision" markdown="1">

**Revision card — News Feed**

- **Push for normal users (fan-out on write), Pull for celebrities
  (fan-out on read)**. The threshold (≈10K followers) is the knob.
- **Redis-backed `timeline_cache`** per user, capped at last ~800
  post_ids. Hydrate on read.
- **Candidate generation + ranker** is the modern shape: candidates from
  push+pull; ranker scores them; final top-K.
- **Celebrity partition + replicas + edge cache** keeps hot-author
  bursts cheap.
- **Snowflake IDs** for posts → time-sortable.
- **Eventually consistent** counts; **strong** for the post itself.

</div>
