# Search Autocomplete (Typeahead)

You type "sys" and a dropdown shows "system design", "system design interview",
"systemd", "sysadmin". That's autocomplete — and at Google scale it's a small
miracle of latency. The repo has a clean in-memory `Trie + frequency` version;
this chapter scales it to a service that returns suggestions in under 100 ms
for queries from billions of users.

## Step 1 — Scope and back-of-envelope

### Functional requirements

- Given a prefix, return the **top-K suggestions** sorted by popularity (and
  tie-broken alphabetically).
- Suggestions reflect **recent** popularity, not just all-time.
- The system **learns**: a query a user actually picks should rise in the
  ranking.

### Non-functional

- **Latency:** p99 < **100 ms** end to end. Users type fast; slow autocomplete
  is worse than no autocomplete.
- **Reads enormous, writes batched.** A user types 5–10 keystrokes per search;
  each keystroke hits the service.
- **Eventually consistent ranking** is fine. New queries can show up in the
  index minutes later.
- **Global** — serve from the user's nearest region.

### Back-of-envelope

| Quantity | Estimate |
|---|---|
| Daily users | 500M |
| Searches per user / day | 10 |
| Keystrokes per search | 6 (typed) |
| **Autocomplete QPS** | 500M × 10 × 6 / 86,400 ≈ **350K /sec average** |
| Peak QPS | ~**1M /sec** (cache+CDN-able) |
| Unique searched phrases | 50M |
| Avg phrase length | 20 chars |
| Trie storage | 50M × 20 × ~30 B per node ≈ **30 GB** (per trie copy) |

The huge insight: **autocomplete is read-heavy and cacheable** — most users
type the same prefixes. We can serve a near-infinite QPS off cache.

## Step 2 — High-level design

<pre class="diagram">
                       writes (search events)
     client ─▶ search ──┬──▶ event log (Kafka)
                        │
                        │  every ~10 min
                        ▼
                 ┌───────────────┐
                 │  Aggregator   │  → top-K per prefix → Trie shards
                 │  (Spark / Flink)│
                 └───────────────┘

                       reads (typing)
     client ─▶ CDN ─▶ Edge cache ─▶ Autocomplete service ─▶ Trie shard (in-mem)
</pre>

Two separate paths: a slow, batchy **write path** that rebuilds the ranked
trie every few minutes, and a fast, cached **read path** that serves
suggestions in single-digit milliseconds.

### API contract

```text
GET /autocomplete?q={prefix}&k=10&locale=en-US
  200: { suggestions: [{text, score}], asOf: <timestamp> }

POST /search-events                       (fired by the main search page)
  body: { query, userId, ts }
```

### Data structures

The serving side is a **Trie**, exactly like the repo's `Trie.java`, but with
each node augmented:

```text
TrieNode:
  children: Map<char, TrieNode>
  isEnd:    bool
  topK:     fixed-size sorted list of (phrase, score)  ← the magic
```

Storing **the top-K phrases at each node** is what makes this fast. When the
user types `sys`, you walk three edges to a node and read its `topK` directly —
no subtree traversal at query time. The cost is paid at *build* time, in the
aggregator.

## Step 3 — Deep dive

### 3a — Why "top-K per node" is the whole trick

A naive trie returns "all phrases under the prefix node, then sort"; for
popular prefixes this is millions of phrases and O(N log K) per query — way
too slow. With **top-K precomputed** on each node:

- Query time = O(prefix length) — typically 3–6 hops, no allocation.
- Memory cost = K × node count. For K=10 and 30 GB raw trie, the augmented
  trie is roughly 2× the size — still fits in memory on one beefy box.

The downside: writes are no longer cheap, which is why we batch them.

### 3b — The batch build

Every ~10 minutes the aggregator runs roughly this:

```text
1. Consume the last 10 min of search events from Kafka.
2. Increment a counter per phrase   (counts[phrase] += 1).
3. Merge with the rolling window     (e.g. 7-day exponential decay).
4. For each phrase, walk its prefix path; update each node's topK if
   this phrase's score deserves a slot.
5. Atomically swap the new trie into the serving tier (blue/green).
```

The atomic swap is the key operational detail — queries must never see a
half-built trie.

### 3c — Sharding the trie

One trie is 30 GB *per copy*. Two copies per server (blue + green) → 60 GB.
That's fine on one beefy box, but we want horizontal scaling for:

- **Read QPS** — 350K/sec across a fleet.
- **Multi-region** — each region needs its own serving cluster.

Sharding strategy: **by the first 1–2 characters of the prefix**.

<pre class="diagram">
   Shard A: prefixes starting a..d
   Shard B: prefixes starting e..i
   Shard C: prefixes starting j..p
   Shard D: prefixes starting q..z
</pre>

A request for `q=sys` routes only to shard D. Within a shard, queries are
read-only — we can replicate freely for read scale.

**Why not hash sharding?** Because the natural query is "all phrases starting
with X", which is a *range* operation on the keyspace. Hash sharding scatters
the answer; range sharding keeps it local.

Hotspots: certain first-letters get more traffic. Mitigation: subshard the hot
range (e.g., further split `s` into `sa-sm` and `sn-sz`).

### 3d — Ranking — more than just count

A pure "most popular" ranking is wrong in three ways. Real systems blend
signals:

- **Recency.** A query that was hot last week shouldn't crowd out one that's
  hot today. Use exponential decay (`score = score * 0.9 + new_count`).
- **Personalization.** Add a small boost for queries the *user* has typed
  before. Maintained per-user in a small KV; combined at query time.
- **Locale.** Each locale has its own trie (Hindi prefixes go to the Hindi
  trie). Otherwise unrelated phrases pollute results.
- **Quality filters.** Demote profanity, deduplicate near-identical phrases
  (`new york` vs `New York`).

The aggregator computes the **base ranking** with recency + quality; the edge
service blends in personalization at query time.

### 3e — Read-path caching

Even single-digit-ms trie lookups are too slow at 1M QPS without help.

1. **CDN edge cache** keyed on `(prefix, locale)` with short TTL (e.g. 60s).
   Catches the head of the distribution — most users type the same things.
2. **In-process LRU cache** in each serving box. Catches the long tail that
   bypasses the CDN.
3. **Negative cache** for prefixes that have no suggestions, so adversarial
   keystrokes don't pound the trie.

Hit rates of 90%+ at the CDN are easy because of how human typing distributes
(Zipf). The trie sees only the actual misses.

### 3f — How new queries enter the index

A fresh trending query ("oscars 2026") won't appear in autocomplete until the
next batch. Two solutions, layered:

- **Short cycle for the head.** Run a smaller, faster aggregation (every
  60 sec) over only the top X% of high-cadence queries; merge into the main
  trie at the edge.
- **Trie diff push.** The aggregator emits a *diff* of nodes that changed
  since the last build. Edges apply the diff in place rather than swapping a
  whole 30 GB tree.

These let new queries appear in 1–2 minutes instead of 10.

### 3g — Multi-region

Each region runs an independent serving stack (CDN + autocomplete service +
trie cluster). They all consume from the **same Kafka event stream** so
rankings converge globally. Drift between regions is acceptable — autocomplete
isn't transactional.

For *truly* local trends (a regional news story), a per-region boost layer at
the edge mixes in a small "regional top-K" trie.

### 3h — Privacy and safety

Two real concerns that interviewers raise on this design:

- **Suggesting private information.** If a user accidentally typed their phone
  number into search once, you don't want it suggesting to others. Filters:
  threshold on minimum unique users who searched the phrase before it can
  surface; regex-based PII blockers.
- **Adversarial inputs.** Don't surface harmful suggestions (self-harm, etc.).
  Maintain a blocklist; route some prefixes to a safety-aware ranker.

## Step 4 — Wrap up

### Bottleneck at 10× scale

10× QPS (10M/sec) is comfortably absorbed by the CDN. The real strain is on
the **aggregator** — recomputing top-K for 50M phrases × every 10 min × growing
event stream. Mitigation: incremental aggregation (only recompute prefixes whose
top-K could have changed), not a from-scratch rebuild.

### Failure modes

| Failure | Mitigation |
|---|---|
| **Aggregator down for hours** | Trie keeps serving the last good build; new queries don't appear, no other impact |
| **One trie shard crashes** | Replica takes over (read-only data; many replicas) |
| **CDN miss storm** | Per-server in-process LRU absorbs; pre-warm on deploy |
| **Bad data in Kafka** (poisoned phrase) | Aggregator skips invalid phrases; alert |

### What's out of scope

- **Spell correction** ("did you mean…"). Different problem (edit distance).
- **Semantic suggestions** ("near me" awareness). Needs query understanding.
- **Voice prefixes.** Speech-to-text first, then this.

### Trade-off summary

| Choice | Take | Pay |
|---|---|---|
| Top-K precomputed at every node | O(prefix) query time | Build time + memory cost |
| Range shard by first char | Locality on the natural query | Manual hotspot handling |
| 10-min batch + 1-min head | Fresh-enough rankings | Two pipelines to operate |
| CDN edge cache | 90%+ traffic absorbed | Cache invalidation lag |

<div class="revision" markdown="1">

**Revision card — Autocomplete**

- **Data structure:** **Trie** with each node carrying a **top-K** of the
  best phrases beneath it. Query = O(prefix length).
- **Two pipelines:** slow batchy write path (Kafka → aggregator → trie swap)
  + fast cached read path (CDN → edge cache → trie shard).
- **Shard by prefix range** (first 1–2 chars), not hash — autocomplete is a
  range query.
- **Rank with recency** (exponential decay) + quality + personalization.
- **CDN with short TTL** absorbs ~90% of traffic.
- **Atomic blue/green swap** of the trie; diffs for low-latency updates.

</div>
