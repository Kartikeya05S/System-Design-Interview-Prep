<div class="title-page">
<div class="title">News Feed</div>
<div class="subtitle">A Complete System Design — LLD to Production HLD (Twitter / Instagram)</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

A user opens the app; they see a personalized timeline of posts
from people they follow. Under that simple UX is the **canonical
fan-out problem of the modern internet** — when one user (Taylor
Swift) posts to 95 million followers, who does the copying, and
*when*?

This book takes a news-feed system from a single-process LLD with
in-memory lists to the production architecture that serves 6
billion feed reads per day at sub-200ms p99. It's the design
question almost every social product wrestles with — Twitter,
Instagram, Facebook, LinkedIn, TikTok, Reddit — and the answer is
always some variant of the same trade-off: **push vs pull**.

Two ladders:

- **The LLD ladder.** A `Post`, a `Follow`, a `User`, a `Feed`
  service that builds a timeline by reading the recent posts of
  the people you follow.
- **The HLD ladder.** The same operations distributed: per-user
  **timeline caches** in Redis (the "push" side), per-author
  **post stores** (the "pull" side for celebrities), a fan-out
  pipeline that does the per-follower writes for normal users,
  and a CDN-fronted hydration layer that returns post bodies for
  the IDs in the timeline.

Two ladders, one signature trade-off — **push for normal users,
pull for celebrities, hybrid in the middle.**

Alex Xu's 4-step framework for the HLD half; the 6-step LLD
playbook.

# Part I — The Problem

## Chapter 1 — What a news feed actually is

The user opens their app. They see:

```text
┌───────────────────────────────────┐
│ Alice posted 2 minutes ago        │
│ "just had the best coffee"        │
│ ♥ 12  💬 3  ↗ 1                  │
├───────────────────────────────────┤
│ Bob posted 14 minutes ago         │
│ "look at this sunset"             │
│ [photo]                           │
│ ♥ 89  💬 22  ↗ 5                 │
├───────────────────────────────────┤
│ Carol reposted Dan's post (1h ago)│
│ Dan: "anyone else seeing this?"   │
│ [video]                           │
├───────────────────────────────────┤
│ ...                               │
└───────────────────────────────────┘
```

That's the feed. Eight to twenty items, ranked by recency (and in
modern systems, also by relevance via ML). Each item is a "post"
authored by someone the user follows, or recommended by an
algorithm.

The system that produces this:

1. **Knows who the user follows** (the social graph).
2. **Knows the recent posts** from each of those people.
3. **Merges them in time order** (or scores them by relevance).
4. **Returns the top N** within ~200 ms.
5. **Updates** as new posts come in (push notifications, badge
   counts).

That's the surface. Underneath:

- **Reads dominate writes by 60:1 or more.** Most people open the
  app many times a day; few post.
- **The distribution of "followers per user" is wildly
  Zipfian.** Most people have 100s of followers; celebrities
  have millions or tens of millions.
- **Recency matters but not absolutely.** A post 6 hours ago can
  outrank one 2 minutes ago if the older one is far more relevant
  to you.
- **Personalization is the entire game.** No two users see the
  same feed.

### The classic interview question

"Design Twitter" or "Design Instagram's feed" or "Design Facebook
News Feed" — they're variants of this same problem. **The answer
hinges on push vs pull**, and we'll spend most of Part III on it.

### Where the feed lives

```text
   poster ──▶ POST /posts ──▶ Post service ──▶ Post store
                                  │
                                  ▼ event
                            Fan-out service
                                  │
              ┌───────────────────┼──────────────────┐
              ▼                                       ▼
       per-follower                          (celebrities have
       timeline caches                       no fan-out — pull
       (write-time push)                     at read-time)

   reader ──▶ GET /timeline ──▶ Feed service ─┐
                                                ▼
                                       merge push + pull
                                                ▼
                                       hydrate post bodies
                                                ▼
                                       return top N
```

**Reading the diagram.** Two paths — write and read — meet only in
the user's open app.

- **Write path:** A post is created and a *fan-out service* (the
  "push" side) writes the post id into each follower's timeline
  cache. For users with millions of followers, this is **not
  done** at write time (would be a write storm) — those posts are
  fetched at read time instead.
- **Read path:** The user opens the app; the *feed service* reads
  their pre-built timeline cache, also reads recent posts from
  the celebrities they follow (the "pull" half), merges, ranks,
  and returns the top N.

This **hybrid push-pull architecture** is the news-feed pattern.
Twitter uses it. Instagram uses it. Facebook uses it (with
variants). It's the right answer when followers-per-user is
heavy-tailed.

## Chapter 2 — Clarifying requirements (Alex Xu, Step 1)

### Functional requirements

**Must-have**

- A user **follows** other users.
- Following users **post**; the user sees their posts in a feed.
- The feed is **chronologically ordered** (modern systems blend
  in relevance; we cover both).
- **Pagination** — infinite scroll.
- **Like, comment, repost** counts visible (eventually consistent).

**Should-have**

- **Relevance ranking** — a learned model orders the top-K
  candidates.
- **Real-time updates** — new posts appear without manual refresh
  (badge counts; sometimes auto-inserted).
- **Repost / share** with attribution.
- **Mute / block** to filter the feed.

**Nice-to-have / out of scope**

- Ads insertion — a separate ad service splices in.
- DMs — different system (the Chat chapter).
- Stories / ephemeral content — different storage and delivery.

### Non-functional requirements

| Quality | Target |
|---|---|
| **Feed-open p99 latency** | < 200 ms |
| **Post-publish latency** | < 1 s before visible to first follower |
| **Read availability** | 99.99% — broken feed is the most-visible outage |
| **Write availability** | 99.9% — posting can be briefly broken |
| **Consistency** | Eventually consistent (a post takes seconds to appear in followers' feeds — fine) |
| **Read QPS (peak)** | ~700,000/sec |
| **Write QPS (peak)** | ~5,000/sec |

The two dominant qualities:

> *"This is a read-heavy, eventually-consistent, personalized
> ranking system with a heavy-tailed follower distribution that
> demands push for the median user and pull for celebrities."*

Memorize the four phrases — **read-heavy, eventually-consistent,
personalized-ranking, heavy-tailed**.

### Assumptions

1. **Identity is upstream.** We get authenticated `userId`.
2. **The social graph already exists** — we don't design "follow"
   in this book (that's a separate KV/graph design).
3. **Media (photos, videos) lives in a separate object store.**
   Posts carry URLs; we don't worry about media delivery here.
4. **Counts (likes, comments) lag by seconds.** Acceptable for
   feed UX.
5. **No federated content** — single platform, all users on our
   system.

### Out of scope (and why)

| Excluded | Why |
|---|---|
| Ad insertion | Separate ad-server that splices into the feed candidates |
| ML training pipeline | We use the trained ranker; training is a separate offline system |
| DMs | Different system (Chat) |
| Stories / ephemeral | Different storage; out of feed scope |
| Search | Different system (Search Engine) |

## Chapter 3 — Back-of-envelope estimation

### The first number: feed reads per second

```text
DAU                          = 200,000,000
feed opens per DAU per day    = 30
total feed reads per day      = 6,000,000,000
average per second            = 6B / 86,400 ≈ 70,000/sec
peak factor (10×, mornings)   → 700,000/sec
```

**~700K feed reads/sec at peak.** This is the design driver.

### The second number: posts per second

```text
DAU posting daily ratio   = 0.5%  (most people don't post)
posts per day             = 200M × 0.5% × ~1 post  = 1M/day
average per second        = 1M / 86,400 ≈ 12/sec
peak factor (huge events) → 5,000/sec
```

**~5K posts/sec at peak.** Comfortable on any modern DB.

### The third number: the read-to-write ratio

```text
read:write = 700,000 / 5,000 = 140 : 1
```

This is the ratio that **decides everything**. Reads dominate
140-fold; we cache aggressively, push to per-follower timelines
to make reads cheap, and accept any complexity on the write side.

### The fourth number: the follower distribution

A power-law distribution. Median user follows ~150 people; some
celebrities are followed by 100M+:

```text
median user followers            ≈   200
P50 user follows                 ≈   150
P99 user followers               ≈ 50,000
top 0.01% (celebrities)          ≈ 10M-100M followers
```

**The top-0.01% is the entire problem.** If we pushed Taylor
Swift's tweets to 100M follower-inboxes synchronously, the system
would melt. We **pull** her posts at read time instead.

### The fifth number: storage

```text
post record (avg)          = 500 B (text + metadata; URLs for media)
posts per year             = 1M × 365 = 365M
storage per year (posts)   = 365M × 500 B = 180 GB / year
timeline cache entries     = (avg user has 800-cached-post-IDs) × 200M users × 16 B per id
                          = 200M × 800 × 16 B = 2.5 TB total
```

**Posts are tiny; timeline caches dominate storage.** 2.5 TB of
Redis caches is large but tractable (~20 r5.4xlarge nodes).

### What the numbers tell us

- **140:1 reads:writes** → cache everything; the timeline cache is
  the structural choice.
- **5K writes/sec is trivial** for any DB.
- **The follower distribution is heavy-tailed** → hybrid
  push-pull, NOT pure push.
- **Media storage dominates** (we leave it to a separate object
  store).

## Chapter 4 — One sentence

> *"We're building a 700K-feed-read/sec personalized news-feed
> system with hybrid fan-out (push to per-follower timeline caches
> for normal users; pull at read-time for celebrities), Redis-
> backed timeline caches capped at the last ~800 post IDs, a
> separate post store for full content, and a ranker that scores
> the merged candidates before returning the top 20."*

That sentence is the architecture.
