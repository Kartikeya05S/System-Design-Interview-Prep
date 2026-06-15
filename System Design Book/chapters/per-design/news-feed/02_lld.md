# Part II — Low-Level Design

A news-feed LLD is the single-process kernel: data model for
users, follows, posts; the service that builds a feed by reading
recent posts from the people you follow. Useful as a prototype, as
a test target, and as the kernel that scales up into the
distributed version.

## Chapter 5 — The six-step playbook

1. **Scope.** One-process news feed: user follows other users;
   reads posts from those they follow, sorted by recency.
2. **Nouns.** `User`, `Follow`, `Post`, `Feed`, `Timeline`,
   `FeedService`, `RankingStrategy`.
3. **Behaviors.** `service.post(userId, content)`,
   `service.follow(follower, followee)`,
   `service.unfollow(follower, followee)`,
   `service.getTimeline(userId, before=null, limit=20)`.
4. **Pattern.** **Strategy** for ranking (recency, blended,
   personalized).
5. **API.** Above + `getPostStats` for like/comment counts.
6. **Hard part.** Efficiently merging many followees' posts at
   feed-open time — the kernel of the push vs pull decision.

## Chapter 6 — The class diagram

```text
                ┌──────────────┐
                │ User         │
                │  id, name    │
                │  followees   │ ← set of other userIds
                └──────────────┘
                       │
              follows  │
                       │
                       ▼
                ┌──────────────┐
                │ Follow       │ (or just stored in the user's followees set)
                │  follower_id │
                │  followee_id │
                │  created_at  │
                └──────────────┘

                ┌──────────────┐
                │ Post         │
                │  id, user_id │
                │  content     │
                │  created_at  │
                │  like_count  │ (denormalized)
                │  comment_count│
                └──────────────┘

                ┌──────────────────────────────────────┐
                │ FeedService                          │
                │   users: Map<id, User>               │
                │   posts: Map<id, Post>               │
                │   postsByUser: Map<userId, List<Post>>│
                │   rankingStrategy: RankingStrategy   │
                │   ─────────────────────              │
                │   post(userId, content)              │
                │   follow(a, b) / unfollow(a, b)      │
                │   getTimeline(userId, limit)         │
                └──────────────────────────────────────┘

                ┌──────────────────────────┐
                │ RankingStrategy (interface)│
                │   score(post, user)        │
                └──────────────────────────┘
                       │
                       ├── RecencyRanking      (just sort by ts)
                       ├── BlendedRanking      (recency + count signals)
                       └── PersonalizedRanking (a model)
```

**Reading the diagram.** The pieces:

- **`User`** has a set of followees (in-process; in HLD this is a
  graph DB / KV).
- **`Post`** has an author, content, timestamp, counts.
- **`FeedService`** holds `users`, `posts`, and the **inverse
  index** `postsByUser` (so finding "posts by user X" is O(1)).
- **`RankingStrategy`** is the swappable scorer.

The signature pattern is **Strategy** for ranking. The signature
hard part is **the read** — `getTimeline` — which has to be O(K log
K) at worst, not O(N) where N is all posts.

## Chapter 7 — Code walkthrough

### 7.1 The entities

```java
public class User {
    private final String id;
    private final String name;
    private final Set<String> followees = new HashSet<>();
}

public class Post {
    private final String id;
    private final String userId;
    private final String content;
    private final long createdAt;
    private final AtomicLong likeCount = new AtomicLong(0);
    private final AtomicLong commentCount = new AtomicLong(0);
}
```

**Three notes:**

1. **`followees` is a set per user.** O(1) "do I follow X?" check;
   `followees.add(x)` and `followees.remove(x)` for follow/unfollow.
2. **`AtomicLong` for counts.** Like/comment increments are
   lock-free.
3. **Post is immutable except for counts.** The text doesn't
   change; only the engagement state does.

### 7.2 The `FeedService.post`

```java
public Post post(String userId, String content) {
    User u = users.get(userId);
    if (u == null) throw new IllegalStateException("unknown user");
    Post p = new Post(UUID.randomUUID().toString(), userId, content, now());
    posts.put(p.getId(), p);
    postsByUser.computeIfAbsent(userId, k -> new CopyOnWriteArrayList<>()).add(p);
    return p;
}
```

`CopyOnWriteArrayList` for the per-user post list:
- Writes (new posts) are rare per user (most users post once a day).
- Reads (other users reading my posts) are frequent.
- CoW is the right trade-off.

In a production system this list is replaced by a **time-sorted
data structure on disk** (or a Redis sorted set, in the HLD).

### 7.3 The `FeedService.getTimeline`

The interesting one:

```java
public List<Post> getTimeline(String userId, int limit) {
    User u = users.get(userId);
    if (u == null) throw new IllegalStateException();

    // Pull recent posts from each followee.
    List<Post> candidates = new ArrayList<>();
    for (String followeeId : u.getFollowees()) {
        List<Post> theirPosts = postsByUser.get(followeeId);
        if (theirPosts == null) continue;
        // Take the last K posts; reverse iteration since newest at end.
        int size = theirPosts.size();
        int from = Math.max(0, size - 50);   // top 50 per author
        candidates.addAll(theirPosts.subList(from, size));
    }

    // Rank.
    candidates.sort((a, b) -> rankingStrategy.compare(a, b, u));

    return candidates.subList(0, Math.min(limit, candidates.size()));
}
```

**Three observations:**

1. **This is O(F × K)** where F = number of followees, K = per-
   author posts kept. For a user following 200 people with 50
   posts each, that's 10,000 candidates — sortable in 10 ms.
2. **For a user following 5000 people** (power users), that's
   250K candidates — slow. **The HLD's answer: pre-build the
   timeline at write-time** (push) instead of merging at read-time
   (pull).
3. **The ranking is the Strategy.** Recency, blended, or
   personalized — swappable without changing this method.

### 7.4 The ranking strategies

```java
public interface RankingStrategy {
    int compare(Post a, Post b, User reader);
}

public class RecencyRanking implements RankingStrategy {
    public int compare(Post a, Post b, User reader) {
        return Long.compare(b.getCreatedAt(), a.getCreatedAt()); // newest first
    }
}

public class BlendedRanking implements RankingStrategy {
    private static final double RECENCY_WEIGHT = 1.0;
    private static final double ENGAGEMENT_WEIGHT = 0.3;
    private static final double DECAY = 0.95;

    public int compare(Post a, Post b, User reader) {
        return Double.compare(score(b, reader), score(a, reader));
    }

    private double score(Post p, User reader) {
        double ageHours = (now() - p.getCreatedAt()) / 3_600_000.0;
        double recency = Math.pow(DECAY, ageHours);
        double engagement = Math.log1p(p.getLikeCount() + p.getCommentCount());
        return RECENCY_WEIGHT * recency
             + ENGAGEMENT_WEIGHT * engagement;
    }
}
```

The blended scorer is the Hacker News / Reddit-style algorithm:
**time-decayed engagement score**. New posts dominate; older posts
with high engagement can still hold ground.

Production systems replace `BlendedRanking` with a **personalized
ML ranker** that scores each candidate based on the reader's past
clicks, the author's affinity to the reader, content match, etc.
We mention it; LLD doesn't implement it.

## Chapter 8 — Concurrency

| Race | Fix |
|---|---|
| Two threads posting at the same time for the same user | `postsByUser.computeIfAbsent` + `CopyOnWriteArrayList.add` |
| Read of timeline while a new post is added | CoW snapshot — reader sees pre-write list |
| Concurrent like increments | `AtomicLong.incrementAndGet` |
| User unfollow during a feed read | `followees` is iterated as a snapshot; mild staleness is fine |
| Two follows for the same pair | `followees` is a `Set` — second add is no-op |

The whole LLD is designed to be **lock-free on the read path**. The
feed open shouldn't be slowed by other users posting.

## Chapter 9 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| `CopyOnWriteArrayList` for posts per user | Lock-free reads | Writes O(n) per user; fine because rare |
| Strategy for ranking | New rankers drop in | One interface |
| Atomic counts | Lock-free | Counts visible to readers immediately (no transaction with the post) |
| Merge-at-read | Simple; correct | Slow for users following 1000s |
| In-memory only | No persistence; not durable | The HLD moves this to disk |

## Chapter 10 — Wrap-up

Five things on the whiteboard:

1. **Four entities.** User, Post, Follow, RankingStrategy.
2. **One signature pattern.** Strategy for ranking.
3. **One inverse index.** `postsByUser` for O(1) "posts by author".
4. **One concurrency primitive.** `CopyOnWriteArrayList` for the
   posts-per-user list.
5. **Hard part:** merging many followees' posts at read time, which
   the HLD will solve with **pre-built per-follower timeline
   caches**.

The LLD survives almost verbatim into HLD. The `postsByUser` becomes
a per-user inbox cache (in Redis); `getTimeline` becomes "read the
inbox + read the celebrities + merge"; the ranking strategy lives in
a stateless service. Same shape.
