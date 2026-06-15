# Part III — High-Level Design

The LLD's single trie was 300 GB. That's too much for one box at
1M queries/sec — we need horizontal serving. The HLD shards the
trie across nodes by prefix range, serves through a CDN, and
rebuilds via a streaming aggregator every 10 minutes.

Alex Xu's four steps.

## Chapter 13 — Step 1 recap

From Part I:
- 1M req/sec peak, ~150K post-CDN.
- 300 GB per trie copy; sharded across ~10 nodes per region.
- Per-locale, per-region indexes.
- Eventually consistent ranking (1-2 min lag is fine).

Dominant qualities: **read-heavy, latency-critical, precomputed,
eventually-consistent**.

## Chapter 14 — Step 2: propose the design

### 14.1 The architecture

<pre class="diagram">
                              WRITE PATH
                              ──────────
   user actually
   searches "system design"
        │
        ▼
   ┌────────────────────┐
   │ Search service     │ ──▶ ┌──────────────────┐
   └────────────────────┘     │ Kafka: search    │
                              │ events           │
                              └──────┬───────────┘
                                     │
                                     ▼
                              ┌──────────────────┐
                              │ Aggregator (Flink│  every ~10 min:
                              │ / Spark Streaming│  count phrases in
                              │ batch every 10m) │  trailing window
                              └──────┬───────────┘
                                     │
                                     ▼
                              ┌──────────────────┐
                              │ Trie builder     │  builds new tries
                              │                  │  per (locale, range)
                              └──────┬───────────┘
                                     │
                              ┌──────┴────────────┐
                              ▼                    ▼
                       blue/green swap     diff push (head queries)
                       (full rebuild)      (low-latency updates)
                              │                    │
                              ▼                    ▼
                          ┌────────────────────────────┐
                          │ Trie serving cluster        │
                          │ (10 nodes per region,       │
                          │  range-sharded)             │
                          └────────────────────────────┘
                              READ PATH
                              ─────────
   typing "sys"
        │
        ▼
   ┌────────────────┐    ┌──────────────────┐    ┌──────────────────┐
   │ CDN edge cache │ ──▶│ Autocomplete API │ ──▶│ Trie shard      │
   │ (per region,   │    │ (stateless;      │    │ (range-sharded; │
   │  TTL ~60s)     │    │  routes by       │    │  in-memory      │
   │                │    │  prefix range)   │    │  serving)       │
   └────────────────┘    └──────────────────┘    └──────────────────┘
                                                          │
                                                          ▼
                                                 returns precomputed
                                                 top-K from the node
                                                 for the input prefix
</pre>

**Reading the diagram.** Two paths.

**Write path (top):**
1. **User actually searches** (not just typing). The search
   service logs the search to Kafka.
2. **Aggregator** consumes events in 10-minute windows; counts
   per-phrase frequency over a rolling time window with decay
   (chapter 18).
3. **Trie builder** takes the aggregated frequencies and produces
   the new tries per (locale, prefix range).
4. **Serving cluster updates**: either a full atomic blue/green
   swap, or a diff push for popular query updates.

**Read path (bottom):**
1. **User types** → CDN.
2. CDN returns cached suggestions if hot (most are, given Zipfian
   distribution).
3. On miss, autocomplete API routes to the trie shard owning the
   prefix range.
4. Trie shard returns precomputed top-K for the prefix.

The asymmetry — **slow batch builds, fast online reads** — is
the design's structural choice. The trie's precomputed top-K does
the heavy lifting on the read side; the aggregator does it on the
write side.

### 14.2 API contract

```text
GET /v1/autocomplete?q={prefix}&k=10&locale=en-US

  → 200 OK
  Cache-Control: public, max-age=60
  {
    "suggestions": [
      {"text": "system design", "score": 100.0},
      {"text": "system design interview", "score": 85.3},
      ...
    ],
    "as_of": "2026-05-28T10:30:00Z"
  }


POST /v1/search-events                 (internal, called by Search)

  body: { "query": "...", "userId": "...", "ts": ..., "locale": "..." }
  → 204
```

**Cache-Control headers** are critical — CDN caches by full URL
including the prefix. Hot prefixes get cached for 60s; new
prefixes go straight through.

### 14.3 Data model

```text
search_events (Kafka topic)
  phrase, user_id, locale, ts

trie_shards
  shard_id: e.g., "en-US:a-d"
  trie_blob: serialized trie + topK
  built_at: timestamp

user_recent_queries (Redis, per user)
  key: user_recent:{user_id}
  type: list (last N queries)
  used for personalization
```

The serialized trie is shipped to serving nodes via:
- **Pull**: nodes periodically check a manifest.
- **Push**: a notification triggers nodes to fetch the new blob.

## Chapter 15 — Step 3: Deep dive — sharding the trie

A 300 GB trie doesn't fit on one box (or, more precisely,
fitting it leaves no room for query throughput). We shard.

### 15.1 Sharding key choice

Two natural options:

| Key | Why it works | Why it doesn't |
|---|---|---|
| **First 1-2 chars of prefix** | Trivially locate the right shard; in-shard prefix lookup is local | Hot prefixes (`s`, `a`, `m`) are unbalanced |
| **Hash of prefix** | Even load distribution | The natural query is a prefix range, not a single key — hashing scatters answers |

**Range sharding on the first 1-2 chars** is the standard answer.
A request for `q=sys` routes only to the shard owning `s*`. The
in-shard lookup is O(prefix length) — trivially fast.

Hash sharding doesn't fit this problem because **autocomplete is a
range operation**: "all phrases starting with X." Range sharding
keeps the answer local to one shard.

### 15.2 Hot range handling

Inevitably some ranges (e.g., `s*`) are 5× as hot as others
(`x*`, `z*`). Three mitigations:

**Sub-sharding hot ranges.** Split `s*` further: `s[a-m]` and
`s[n-z]` on separate shards. Routing layer knows the split.

**More replicas of hot ranges.** Each shard has 3+ replicas; hot
ranges have 5+. Random load across replicas balances QPS.

**Aggressive caching at the edge.** Hot prefixes are precisely
the ones the CDN absorbs best.

### 15.3 The routing layer

Stateless service that maps `(prefix, locale) → shard`:

```python
def route(prefix, locale):
    # Lookup in a config map (cached locally on every API pod).
    # The map says: "en-US:a-d → shards 1,2,3 (replicas)"
    range_key = first_chars(prefix, 2)
    locale_key = locale
    config_key = f"{locale_key}:{range_key}"
    return random.choice(shard_map.get(config_key))
```

Routing is **per-request** but **stateless** — the API pod doesn't
remember anything. Shard map is config; reloaded periodically.

## Chapter 16 — Step 3: Deep dive — the batch build pipeline

The trie is rebuilt every ~10 minutes from search events.

### 16.1 The pipeline

```text
1. Search service → Kafka topic `search-events`
2. Aggregator (Flink) consumes; per (phrase, locale) sums the
   counts in a 7-day rolling window with exponential decay.
3. Output: a stream of (phrase, locale, weighted_count) records.
4. Trie builder reads the latest aggregates; rebuilds tries per
   (locale, prefix range).
5. Builds top-K at every node.
6. Uploads the serialized tries to object store (S3).
7. Notifies serving nodes via Kafka or registry to fetch.
8. Serving nodes download, build in-memory, blue/green swap.
```

**Steps 1-3 are streaming** (continuous). Steps 4-7 are **batch**
(every 10 minutes). The batch step is the slow one, but it's
*off the read path*.

### 16.2 The rolling window with decay

```python
# Weighted count over trailing 7 days with daily decay.
def weighted_count(phrase, locale):
    total = 0
    for day in last_7_days:
        d = day_age()  # 0 for today, 6 for a week ago
        count = events_for(phrase, locale, day)
        total += count * (0.9 ** d)
    return total
```

`0.9^d` gives today's events full weight, yesterday's 90%, two days
ago 81%, etc. **Trending phrases rise quickly; stale phrases fade.**

### 16.3 Two-tier freshness

The 10-minute window is fine for most phrases. But a viral new
query ("oscars 2026") shouldn't take 10 minutes to appear. So we
run a **fast tier**:

```text
fast tier:   every 1 minute, recompute the top-1000 phrases
             of the last 5 minutes; merge into the trie via diff.

slow tier:   every 10 minutes, do a full rebuild from all events.
```

The fast tier is a smaller workload — just the head of the
distribution — so it can run frequently without overloading. New
queries appear within 1-2 minutes.

## Chapter 17 — Step 3: Deep dive — blue/green swap

A fresh trie blob is built every 10 minutes and shipped to serving
nodes. How do we activate it **without serving inconsistent
results during the swap?**

```text
serving node has two pointers:
   current_trie  ← serving reads point here
   pending_trie  ← new blob loads here, in background

1. Download new blob to disk.
2. Build in-memory trie in `pending_trie`. (slow but offline)
3. Atomic compare-and-swap: current_trie = pending_trie.
4. Old current_trie is freed.
```

The read path is `current_trie.searchPrefix(...)`. Step 3 is the
atomic swap — `Atomic<Trie>` reference assignment. **No reader
sees a half-built trie**.

Memory cost: **2× the trie size** during swap (briefly). For a 30
GB per-node shard, that's 60 GB peak. We size nodes for this.

## Chapter 18 — Step 3: Deep dive — ranking + personalization

### 18.1 Base ranking — score formula

```text
score(phrase) =
    weighted_recent_count(phrase, locale)
  - profanity_penalty(phrase)
  - spam_penalty(phrase, sources)
  + quality_boost(phrase, curated_lists)
```

Computed in the trie builder; written into `topK` at each node.

### 18.2 Personalization

Beyond the base ranking, the **user's recent queries** influence
suggestions. Their last 50 queries live in
`user_recent:{user_id}` in Redis.

Two architectural options:

**Server-side rerank.** API pod fetches user's recent queries on
each request, reranks the top-K with personal weights, returns.

| Pros | Cons |
|---|---|
| Easy to update personalization logic | Adds Redis read on every request (~5ms) |

**Client-side rerank.** Client downloads the user's recent
queries periodically (e.g., on app open). On each keystroke, the
client reranks the server's top-K locally.

| Pros | Cons |
|---|---|
| No per-keystroke Redis read | Personalization logic on every client |

For the interview, **server-side rerank is the simpler answer**.
Client-side is faster but means client updates for any logic
change.

### 18.3 The rerank step

```python
def rerank(base_topk, user_id, k=10):
    recent = redis.lrange(f"user_recent:{user_id}", 0, 50)
    recent_set = set(recent)
    scored = []
    for suggestion in base_topk:
        s = suggestion.score
        if suggestion.text in recent_set:
            s += PERSONAL_BOOST
        scored.append((suggestion.text, s))
    scored.sort(key=lambda x: -x[1])
    return scored[:k]
```

Boost phrases the user has searched before. Tiny logic; big UX win.

### 18.4 Privacy filters

Suggestions must not surface:
- Phone numbers
- SSNs
- Emails
- Credit card numbers

The builder scans phrases through a regex + ML classifier; drops or
blocks any with PII. **One-time filter at build time**, not at read
time.

## Chapter 19 — Step 3: Deep dive — caching

### 19.1 CDN at the edge

The CDN sees `(prefix, locale)` as the cache key. For hot prefixes
(`s`, `sy`, `sys`), the CDN returns the suggestions without
touching origin.

```text
Cache-Control: public, max-age=60
```

60 seconds is the tuning knob:
- Longer TTL → more cache absorption, less fresh suggestions.
- Shorter TTL → more origin load, fresher rankings.

For autocomplete, fresh-by-the-minute is overkill; 60s strikes the
balance.

### 19.2 Stale-while-revalidate

```text
Cache-Control: public, max-age=60, stale-while-revalidate=300
```

The CDN serves cached suggestions for up to 60s as fresh; for the
next 300s as "stale," but in the background refetches from origin.
**No user sees latency for a refresh** — they always get the
cached value; the refresh happens behind the scenes.

### 19.3 Negative caching

Some prefixes have no matches (`fjdkfjdk`). Without negative
caching, every keystroke into a nonexistent prefix hits origin.

```text
api response for an empty result:
  Cache-Control: public, max-age=300

(longer TTL than positive results, since "no results" is unlikely
to change quickly)
```

## Chapter 20 — Step 4: Wrap up

### 20.1 At 10× scale

10× = 10M req/sec; ~3.5 PB events/day. Architecture shape unchanged;
more shards per region; more aggregator workers.

### 20.2 At 100× scale

100× pushes the CDN to its limits; per-region clusters become
mandatory; aggregator throughput becomes a real engineering problem
(Flink at this scale needs careful tuning).

### 20.3 Failure modes

| Failure | Mitigation |
|---|---|
| Trie node down | Other replicas serve; manifest skips it |
| Aggregator down | Last good trie remains active; suggestions go stale |
| Blue/green swap fails | Rollback to previous trie; alert |
| CDN cache miss storm | Origin scales; per-pod in-process cache absorbs |
| Bad data in Kafka | Skip events with invalid encoding; alert |
| Per-locale index missing | Fall back to default (en-US) |

### 20.4 What's out of scope

- **Spell correction.** Different problem (edit distance + trie).
- **Semantic search.** ML embeddings — a different system.
- **Cross-locale suggestions.** Hindi prefix → English match.
  Hard problem; rarely needed.

### 20.5 Trade-off summary

| Choice | Take | Pay |
|---|---|---|
| Precomputed top-K at every node | O(prefix) reads | Rebuild cost is O(N × K) |
| Range shard by first char(s) | Single-shard reads; local prefix lookup | Hot ranges need sub-sharding |
| 10-min batch + 1-min fast tier | Fresh-enough; two pipelines manageable | More moving parts |
| Blue/green swap | Atomic visibility | 2× memory briefly |
| CDN with 60s TTL + SWR | ~85-95% cache absorption | Up to 60s staleness |
| Per-locale indexes | Multi-language quality | More shards to manage |
| Server-side personalization rerank | Easy to iterate | Extra Redis read per request |
