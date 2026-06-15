# Part III — High-Level Design

The LLD's `getTimeline` merged at read-time. At production scale,
that doesn't work — a user following 5000 people would do a
5000-way merge on every feed open. The answer is to **pre-build
per-follower timelines at write time** — *push fan-out* — for
normal users, while keeping **read-time merging** for celebrities.

Alex Xu's four steps.

## Chapter 11 — Step 1 recap

From Part I:
- 700K feed reads/sec; 5K posts/sec.
- 140:1 read:write ratio.
- Heavy-tailed follower distribution; celebrities up to 100M
  followers.
- 200M timeline caches × ~800 entries × 16 B = 2.5 TB cache state.

Dominant qualities: **read-heavy, eventually-consistent, hybrid-
fan-out, ML-rankable**.

## Chapter 12 — Step 2: propose the design

### 12.1 The architecture

<pre class="diagram">
                              WRITE PATH
                              ──────────
   user ─▶ POST /posts ─▶ Post service ─┐
                                          │
                                          ▼
                                   ┌─────────────┐
                                   │ Post store  │ (Cassandra, sharded
                                   │ (sharded by │  by user_id; or per-tweet
                                   │  user_id)   │  shard for celebrities)
                                   └──────┬──────┘
                                          │ event
                                          ▼
                                   ┌─────────────────┐
                                   │ Fan-out service │
                                   │  decides: push  │
                                   │  or skip(pull)  │
                                   └────────┬────────┘
                                            │ for normal users
                                            ▼
                                   ┌─────────────────┐
                                   │ Per-follower    │
                                   │ timeline cache  │ Redis: feed:{user_id}
                                   │ (capped at 800) │ → ZSET of post_ids by ts
                                   └─────────────────┘

                              READ PATH
                              ─────────
   user ─▶ GET /timeline ─▶ Feed service ─┐
                                            │
                                            ▼
                                  read feed:{user_id} (push tier)
                                            +
                                  fetch recent posts from celebrities
                                  the user follows (pull tier)
                                            +
                                  ranker scores merged candidates
                                            +
                                  hydrate post bodies from cache/store
                                            ▼
                                  return top N
</pre>

**Reading the diagram.** Two paths that meet at the user's feed
open.

**Write path (top half):**

1. User posts → `Post service` validates and persists to the post
   store.
2. A `Fan-out service` consumes the post event. For the author's
   followers, it checks: is this user a "normal" user (< some
   threshold, e.g., 10K followers) or a celebrity (≥ threshold)?
3. For normal users: **push** — for each follower, append the
   post_id to their `feed:{follower_id}` cache (a Redis sorted
   set capped at the last 800).
4. For celebrities: **skip push entirely** — they don't fan out.
   Their posts live only in the post store.

**Read path (bottom half):**

1. User opens feed → `Feed service` reads the user's
   `feed:{user_id}` from Redis (the push tier — last 800 post_ids
   from normal-user authors they follow).
2. **Identifies the celebrities** the user follows, and fetches
   the last K posts from each (pull tier).
3. **Merges** the two streams; passes through the ranker (recency,
   blended, or ML).
4. **Hydrates** the top N post_ids (reads post bodies from
   Redis/store).
5. Returns the timeline.

The whole system pivots on the **threshold** between "normal" and
"celebrity." Twitter's published number was historically around
100K followers. Below that, push. Above, pull.

### 12.2 API contract

```text
POST /v1/posts
  body: { content, media_urls? }
  Idempotency-Key: <client uuid>
  → 201 { postId, createdAt, authorId }

GET /v1/timeline?cursor=<opaque>&limit=20
  → { posts: [{ id, author, content, createdAt, likeCount, ... }],
      nextCursor: <opaque> }

POST /v1/follows
  body: { followeeId }
  → 201

DELETE /v1/follows/{followeeId}
  → 204
```

**Idempotency-Key on `POST /posts`** prevents duplicate posts from
retries. The post-id is generated client-side or returned in the
ack; either way the server stores the mapping.

**Cursor pagination on the timeline**. A cursor is an opaque
(typically the post_id of the last-seen item + a timestamp); each
page references the cursor of the next.

### 12.3 Data model

```text
posts                                    (sharded by author_id)
  post_id BIGINT PK (Snowflake)
  author_id, content, created_at,
  like_count (denorm), comment_count (denorm),
  media_url?, parent_id (for reposts)

follows                                  (two views)
  forward:  (follower_id, followee_id, created_at)
            PK (follower_id, followee_id) sharded by follower_id
  reverse:  (followee_id, follower_id, created_at)
            PK (followee_id, follower_id) sharded by followee_id

timeline_cache                           (Redis, per user)
  key: feed:{user_id}
  type: ZSET (sorted by ts)
  capped at the latest 800 post_ids

author_recent_posts                      (Redis, per author)
  key: posts:{user_id}
  type: ZSET (sorted by ts)
  capped at the latest 500 post_ids
  TTL refresh on post

user_followees_cache                     (Redis, per user)
  key: followees:{user_id}
  type: SET of user_ids
  TTL 1h, invalidated on follow/unfollow
```

**Two follows views** — forward (who I follow) and reverse (who
follows me) — sharded differently. The forward view is fast for
feed reads (we need "who does Alice follow"). The reverse view is
fast for fan-out (we need "who follows Alice" when she posts).

## Chapter 13 — Step 3: Deep dive — push vs pull

This is the chapter's centerpiece. The trade-off:

### 13.1 The two extremes

**Pure push (fan-out on write).** Every post is written into each
follower's timeline cache. The user's feed open reads one cache and
is done.

| Pros | Cons |
|---|---|
| Reads are trivially O(1) per follower | Writes amplify: 1 post → N writes (N = follower count) |
| Cache contains exactly the user's feed | Celebrities = write storm: 100M writes per post |

**Pure pull (fan-out on read).** Posts only stored once (per
author). Feed open does an N-way merge across all followees.

| Pros | Cons |
|---|---|
| Writes are cheap (one row per post) | Reads do N-way merge per open |
| No celebrity write storm | A user following 1000 people does 1000 lookups |

Each extreme breaks for the opposite case.

### 13.2 The hybrid (the production answer)

**Push for normal users, pull for celebrities.**

```text
post by user U:
    followers = reverse_follow(U)
    if user.follower_count < 10,000:
        for each follower:
            ZADD feed:{follower}, (ts, post_id)
            ZREMRANGEBYRANK feed:{follower}, 0, -801    (cap at 800)
    else:
        # celebrity — skip fanout
        # leave the post in post store; readers will pull it

feed read by user R:
    push_results  = ZRANGE feed:{R}, ts_cursor, +inf
    celeb_posts   = []
    for each celebrity C in R's followees:
        celeb_posts += ZRANGE posts:{C}, ts_cursor, +inf
    candidates = push_results + celeb_posts
    candidates = ranker.rank(candidates, reader=R)
    return top 20
```

Three observations:

1. **The threshold (10K here) is a config knob.** Higher threshold
   = more push (faster reads, more write amplification). Lower
   threshold = more pull (cheaper writes, more read merging).
2. **For a typical user** (following ~200 people, of whom maybe 5
   are celebrities), the read does 1 push-cache lookup + 5
   per-author pulls + a small merge. Sub-50ms.
3. **For a "follow only celebrities" user**, the read is all
   pulls. Still fast (5 lookups × 1ms each).

### 13.3 What about a user who's *both* a celebrity and follows
celebrities?

Same algorithm. Their own posts skip fan-out (celebrity); their
feed is a pull-only stream from the celebrities they follow.

### 13.4 The threshold tuning

How do we choose? Empirically:

- Below the threshold, push amplifies the write rate by the
  median follower count. Median ≈ 200 → 200× amplification.
- Above the threshold, we save the write amplification but add
  read-side merge cost.

At write rate 5K/sec × 200 amplification = 1M writes/sec for
fan-out, which is well within Redis cluster capacity. So **a
relatively low threshold** (10K) is workable.

Real systems sometimes **dynamically adjust** based on per-user
metrics: a normal user who suddenly goes viral gets promoted to
celebrity mode.

## Chapter 14 — Step 3: Deep dive — the read path in detail

```python
def get_timeline(reader_id, cursor=None, limit=20):
    # 1. Load followees (cached).
    followees = followees_cache.get(reader_id)
    if not followees:
        followees = follows_db.get_followees(reader_id)
        followees_cache.set(reader_id, followees, ttl=3600)

    # 2. Read push tier.
    push_post_ids = redis.zrevrange(f"feed:{reader_id}", 0, 199)  # last 200

    # 3. Identify celebrities and pull.
    celebrity_post_ids = []
    for fid in followees:
        if user_metadata.is_celebrity(fid):
            celebrity_post_ids += redis.zrevrange(f"posts:{fid}", 0, 49)  # last 50

    # 4. Merge and rank.
    candidates = push_post_ids + celebrity_post_ids
    candidates_with_ts = [(pid, get_ts(pid)) for pid in candidates]
    ranked = ranker.rank(candidates_with_ts, reader_id)

    # 5. Cursor pagination.
    page = ranked[cursor_offset(cursor) : cursor_offset(cursor) + limit]

    # 6. Hydrate post bodies.
    posts = [hydrate(pid) for pid in page]

    return posts, next_cursor(page)
```

**Step-by-step what's happening:**

1. **Followees** are the social graph we need. Cached for an hour;
   invalidated on follow/unfollow.
2. **Push tier read** is one ZSET range — sub-ms in Redis.
3. **Celebrity pulls**: for each celebrity in the reader's
   followees, read their author cache. If a typical reader follows
   5 celebrities, that's 5 small Redis reads in parallel.
4. **Ranker** scores the merged candidates. In the simple version,
   sort by timestamp; in production, an ML model.
5. **Cursor pagination** for infinite scroll.
6. **Hydration** reads the actual post bodies (text, media URLs,
   counts) from a separate cache.

**Total latency budget:**
- Followees lookup: ~5ms (cache hit) or ~50ms (cache miss).
- Push-tier read: 1ms.
- Celebrity pulls: 5ms total (parallel).
- Ranker: 10–50ms (depends on whether we use ML).
- Hydration: 20ms (parallel batched Redis reads).
- **Total: ~50–100ms p99**.

## Chapter 15 — Step 3: Deep dive — the write/fan-out path

```python
def post(author_id, content):
    # 1. Persist the post.
    post = Post(author_id=author_id, content=content, created_at=now())
    posts_db.insert(post)

    # 2. Also write to author's author-recent cache (for pull tier).
    redis.zadd(f"posts:{author_id}", {post.id: post.created_at})
    redis.zremrangebyrank(f"posts:{author_id}", 0, -501)  # cap at 500

    # 3. Decide fan-out strategy.
    if user_metadata.follower_count(author_id) < CELEBRITY_THRESHOLD:
        # Push to all followers.
        followers = follows_db.get_followers(author_id)
        for follower in followers:
            redis.zadd(f"feed:{follower}", {post.id: post.created_at})
            redis.zremrangebyrank(f"feed:{follower}", 0, -801)
    # else: celebrity — no fan-out

    return post
```

**Three details to call out:**

1. **Author-recent cache** (`posts:{user_id}`) is **always**
   maintained, regardless of celebrity status. This is what the
   pull tier reads.
2. **Push to followers** is the expensive step. For a user with
   5K followers, that's 5K Redis writes — done in parallel via
   pipelining. Roughly 100ms total.
3. **Celebrity threshold check** is fast — one read of cached
   metadata.

### 15.1 Doing the fan-out asynchronously

For users with 5K followers, the write returns quickly (the post
is persisted; followers see it within seconds). For users with
20K followers (just under the threshold), the fan-out is more
expensive.

A practical design: **`POST /v1/posts` returns immediately** with
201. The fan-out happens **asynchronously** via a Kafka event —
the post is in the post store; the fan-out is queued. Followers
see the post within seconds.

```text
POST /v1/posts → Post service:
   persist to posts_db
   write to author cache
   emit "new_post" event on Kafka
   return 201
       │
       ▼
Kafka → fan-out workers:
   read followers from follows_db
   batch-write to follower feeds via Redis pipeline
   (with retry, error handling, dedup)
```

This decouples write latency from fan-out cost.

## Chapter 16 — Step 3: Deep dive — ranking

In modern feeds, ranking is the **central product feature**, not
just sort-by-recency.

### 16.1 Why pure recency is wrong

A user follows 1000 people. New posts arrive faster than they can
read. Pure recency means: "newest first" — but the user might be
more interested in their best friend's post from 2 hours ago than
in 50 fresh posts from random follows.

**Personalization** picks the best candidates from a larger
candidate pool.

### 16.2 The candidate generation step

The push + pull paths produce **candidates**: 200 (push) + 250
(celeb pulls) = ~450 post_ids. Way more than the 20 we display.

### 16.3 The scoring step

Each candidate gets a score:

```text
score(post, reader) =
    recency_factor(post.created_at)
  + affinity_factor(post.author_id, reader_id)
  + engagement_factor(post.like_count, post.comment_count)
  + content_match_factor(post.topics, reader_interests)
  + diversity_penalty(post.author_id, recent_authors_in_feed)
  - already_seen_penalty(reader_id, post.id)
```

The factors are computed by ML; the weighted sum is the score.

### 16.4 The ranker as a separate service

Architecturally:

```text
Feed service ─▶ Candidate generator ─▶ Ranker service ─▶ Top-K
                  (push + pull merge)    (ML model)
```

**Ranker is stateless**, takes ~1000 features per candidate, runs
inference (gradient boosting, deep neural net, or hybrid). For
production-grade systems, the ranker is its own ML serving
infrastructure with its own SLOs.

For our LLD-to-HLD walk, we mention this as a layer; building it
is a separate book.

## Chapter 17 — Step 3: Deep dive — hydration

The timeline cache stores **post_ids only**. The hydration step
reads the actual post content.

```python
def hydrate(post_ids):
    # Try cache first.
    cached = redis.mget([f"post:{pid}" for pid in post_ids])
    misses = [pid for pid, c in zip(post_ids, cached) if not c]

    # Read misses from DB in one query.
    rows = posts_db.select_where_in("post_id", misses)
    for row in rows:
        redis.setex(f"post:{row.id}", 3600, json.dumps(row))

    return assemble_response(cached, rows)
```

**Why this works:**

- **Most posts in the feed are recent** — likely in cache.
- **Batched reads** for any misses.
- **Post bodies are small** (<1 KB) so cache hit rate is high.

A user opening the feed pulls 20 posts; if 18 are cached and 2
need DB lookup, the operation is fast.

## Chapter 18 — Step 3: Deep dive — follow/unfollow

When a user follows a celebrity:

1. **Insert into `follows`** (forward + reverse views).
2. **Invalidate followees cache** for the follower.
3. **Do NOT backfill the timeline cache** — the next feed read will
   pull the celebrity's posts naturally.

When a user follows a normal user (below the celebrity threshold):

1. **Insert into `follows`**.
2. **Invalidate followees cache**.
3. **Optionally backfill**: write the followee's recent posts into
   the follower's timeline cache so they immediately see content.

When a user unfollows:

1. **Delete from `follows`**.
2. **Invalidate followees cache**.
3. **Do NOT clean up the timeline cache** — the old posts will age
   out naturally as the cap is enforced. A slight UX glitch (a
   few stale posts in the feed for a day) is acceptable.

## Chapter 19 — Step 4: Wrap up

### 19.1 At 10× scale

10× = 7M feed reads/sec; 50K posts/sec. Architecture shape
unchanged; more Redis shards, more fan-out workers, more
post-store shards.

### 19.2 At 100× scale

100× hits the **fan-out write amplification** as the dominant cost.
The celebrity threshold drops (more users become "celebrities");
ranker complexity grows; cross-region replication becomes
mandatory.

Twitter at 100× would have ~70M feed reads/sec — beyond which the
push tier itself bottlenecks. **Their solution**: per-region
caches, eventual consistency across regions, and read replicas
specifically tuned for feed reads.

### 19.3 Failure modes

| Failure | Mitigation |
|---|---|
| Fan-out workers backlogged | Posts appear in feeds with delay; acceptable degrade |
| Redis cluster down | Fall back to pure pull (full N-way merge); higher latency but works |
| Post-store down | Reads serve from cache; new posts fail |
| Celebrity follower-count miscomputed | Wrong fan-out decision; one fan-out worker re-runs |
| Ranker model down | Fall back to recency; UX degrades but feed loads |
| Cache eviction storm | Lazy backfill via DB query; latency spikes briefly |

### 19.4 What's out of scope

- **Ads insertion** — separate ad-serving system.
- **Real-time push to mobile** — push tier (FCM/APNS) integration.
- **Per-region replication** — separate consistency story.
- **DMs / Stories** — separate products.
- **Search** — separate system (Search Engine chapter).

### 19.5 Trade-offs summary

| Choice | Take | Pay |
|---|---|---|
| Hybrid push-pull | Best of both worlds | Threshold tuning + two paths to operate |
| Per-follower timeline cache | O(1) feed reads | Storage + write amplification |
| Author-recent cache for pull tier | Cheap celebrity reads | Author cache to maintain |
| Async fan-out via Kafka | Decouples post latency from fanout cost | Slight delay for followers to see |
| ML ranker | Personalized feed | Latency budget for inference |
| Hydrate bodies separately | Cache misses don't break the feed | Two-step read |
| Eventually consistent counts | Cheap | Counts wobble visibly |
