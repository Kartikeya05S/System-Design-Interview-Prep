# Part IV — Operations

## Chapter 21 — Failure modes in detail

### 21.1 Aggregator pipeline lag

**Scenario.** A Flink job's checkpoint takes longer than 10
minutes. The aggregator falls behind by 30 minutes.

**Detection.** Aggregator output lag > 15 min. Alert.

**Mitigation:**
1. **Last good trie remains active.** Serving continues; users see
   suggestions, just from 30 minutes ago.
2. **Scale up aggregator** by adding parallelism (more Flink task
   managers).
3. **Drop priority queries** in the aggregator if needed — focus on
   top-1M phrases only; ignore the long tail.

**Worst case.** Suggestions are 30 minutes stale. Users typing
"oscars 2026" don't see "oscars 2026 winners" appear quickly.
Mildly bad UX; not broken.

### 21.2 Blue/green swap fails

**Scenario.** The serving node downloads the new trie blob, tries
to load it, fails (corrupt blob, OOM during build).

**Detection.** Serving node's build worker logs error;
notification.

**Mitigation:**
1. **Keep serving the previous trie** — `current_trie` never
   updated.
2. **Discard the bad blob**; alert the build pipeline.
3. **Next build cycle** produces a new blob; retry.

**Worst case.** One serving node serves stale suggestions for an
extra cycle. Other nodes are unaffected.

### 21.3 Hot prefix overload

**Scenario.** A celebrity tweets, driving 5x normal traffic on
prefix `t*`. The shard handling `t*` is overwhelmed.

**Detection.** Per-shard QPS metrics; alert.

**Mitigation:**
1. **CDN absorbs**. Most queries for `t*` are cached.
2. **Replica balancing.** The shard's replicas spread the load.
3. **Emergency sub-sharding.** Split `t*` into `t[a-m]` and
   `t[n-z]` on more nodes. Manual operation; takes a few minutes.

**Worst case.** Brief latency spike (1-5 seconds) for users typing
the affected prefix. CDN absorbs most of the impact.

## Chapter 22 — Monitoring

### 22.1 Golden signals (per region)

| Signal | Threshold |
|---|---|
| Autocomplete p99 latency | < 100 ms |
| CDN hit rate | > 80% |
| Origin QPS | < 200K/sec |
| Aggregator lag | < 15 min |
| Build success rate | > 95% |
| Trie shard memory | < 80% |

### 22.2 Product metrics

| Metric | Why |
|---|---|
| Click-through on suggestions | Are users finding what they wanted? |
| Suggestions accepted vs ignored | Quality of ranking |
| Average characters before suggestion clicked | UX quality (fewer = better) |
| Personalization impact (with/without test) | Is personal rerank helping? |

## Chapter 23 — Capacity planning

### 23.1 Scale drivers

| Component | Driver | When to scale |
|---|---|---|
| CDN bandwidth | Total req/sec | Bandwidth > 70% of contract |
| Autocomplete API pods | Post-CDN QPS | CPU > 60% |
| Trie shards | Storage + per-shard QPS | Memory > 70% per shard |
| Aggregator | Event rate | Job lag > 5 min sustained |
| Trie builder | (Locale × range) combinations | Build duration > target |

### 23.2 Cost

At 500M DAU, 1M req/sec peak:

| Component | $/month |
|---|---|
| CDN bandwidth (assume 80% hit rate) | ~$30K |
| Autocomplete API pods | ~$15K |
| Trie serving cluster (10 nodes × per region × 4 regions) | ~$80K |
| Aggregator + builder (Flink cluster) | ~$30K |
| Object store for trie blobs | ~$2K |
| Kafka cluster for events | ~$10K |
| **Total** | **~$167K/month** |

At 30B autocomplete reads/day, that's **$0.0000056 per
autocomplete call**. Astonishingly cheap given the UX it provides.

## Chapter 24 — Migration story

### 24.1 Going from "no autocomplete" to autocomplete

Phase 1: **Build basic trie** (no top-K). Frontend queries it. UX
launches without ranking.

Phase 2: **Add frequency tracking.** Frontend already wired up;
backend learns popularity. Initial rankings come from query
frequency only.

Phase 3: **Add recency decay** in the ranking. Trending queries
rise.

Phase 4: **Personalization.** Per-user reranking.

Phase 5: **PII filters and quality controls.**

Each phase ships independently. The Strategy pattern for ranking
lets us swap without touching the trie or serving layer.

### 24.2 Adding a new locale

1. Set up a new Kafka topic for that locale's events.
2. Add the locale to the aggregator config.
3. Build the first trie for the locale.
4. Add shard mappings in the routing layer.
5. Roll out gradually (1% of users in that locale → full).

# Part V — Comparison and Revision

## Chapter 25 — How real autocomplete systems are built

### 25.1 Google Search Autocomplete

The reference implementation:
- **Multi-pass aggregation** at multiple time windows (1 min, 1
  hour, 1 day, 7 days).
- **Per-locale, per-region indexes.**
- **Heavy ML personalization** — uses query history, location,
  device, time of day.
- **Real-time signals** for breaking news (queries about an
  active event surface in seconds).
- **Spell correction integrated** at the same layer (different
  tries for misspellings).

Architecture is similar to what we describe; the scale is just much
larger (billions of queries/day).

### 25.2 LinkedIn (member name autocomplete)

- **Combined trie + inverted index.**
- **Surface networks**: members in your network rank higher.
- **Per-organization shards** for enterprise customers.

### 25.3 Algolia (the SaaS autocomplete)

- **Hosted as a service** for many customers.
- **In-memory indexes**; sub-10ms responses.
- **Typo-tolerance built in.**

A useful reference for what's possible at the API level.

### 25.4 What the patterns reveal

- **Precomputed top-K per node** is universal.
- **Multi-tier freshness** (slow batch + fast head) is common.
- **CDN at the edge** is universal for high-volume autocomplete.
- **Locale-aware indexes** are mandatory for multi-language.

## Chapter 26 — Interview cheat sheet

A 45-minute answer:

### Minutes 0–5: clarify
- "Top-K suggestions on prefix; sub-100ms; per-locale; trending
  queries appear quickly."
- "Read-heavy, latency-critical, eventually consistent."
- "Scale: 1M req/sec, 350K average."

### Minutes 5–10: back-of-envelope
- "30B autocomplete calls/day → 350K/sec average."
- "50M unique phrases × 20 chars × 30B per node = ~300 GB per trie
  copy."
- "85-95% CDN hit rate."

### Minutes 10–25: high-level design
- Draw: typing → CDN → API → trie shard.
- Draw: search event → Kafka → aggregator → trie builder → swap.
- Range shard by first char(s); top-K at every node.

### Minutes 25–40: deep dives
- **Top-K at every node** is the read-time trick.
- **Two-tier freshness**: 1-min fast + 10-min slow.
- **Blue/green swap** for atomic trie updates.
- **CDN with 60s TTL + stale-while-revalidate**.

### Minutes 40–45: wrap up
- 10× scale → more shards.
- 100× scale → per-region clusters; aggregator engineering.
- Failure modes: aggregator lag → stale suggestions; bad blob →
  rollback; hot prefix → sub-shard.
- Out of scope: spell correction, semantic search.

### What earns "great" vs "good"
- **Naming "precomputed top-K at every node"** as the trick.
- **Two-tier freshness pipeline** for trending queries.
- **Blue/green swap** for atomic updates.
- **Range sharding (not hash)** — explain why hash is wrong.
- **Personalization on top, not in the trie**.

## Chapter 27 — Revision card

<div class="revision" markdown="1">

**Revision card — Search Autocomplete**

**Three numbers**
- 1M req/sec peak; 350K average; 85-95% CDN hit rate.
- 50M unique phrases × 20 chars × 30 B per node = ~300 GB per
  trie copy.
- Rebuild every 10 min; fast-tier diff every 1 min.

**LLD**
- 3 classes: AutocompleteService, Trie, TrieNode.
- **Precomputed `topK` at every TrieNode** — this is the trick.
- `searchPrefix` is **O(prefix length)**, not O(matches).
- Frequency tracked in a separate `ConcurrentHashMap`.
- `rebuildTopK` is post-order traversal merging children's
  top-K.

**HLD architecture**
- **CDN → autocomplete API → range-sharded trie cluster**
  (in-memory).
- **Range shard by first 1-2 chars** of prefix (not hash —
  autocomplete is a range operation).
- **Per-locale, per-region** clusters.
- **Atomic blue/green swap** when a new trie ships.

**Write pipeline**
- Search service → Kafka events.
- Aggregator (Flink) batches every 10 min; rolling 7-day window
  with daily decay.
- **Fast tier**: top-1000 phrases every 1 min for trending.
- Trie builder: writes serialized blobs to S3; serving nodes
  fetch and swap.

**Read path**
- 85-95% of queries absorbed by CDN.
- Origin: API routes by prefix range → trie shard → returns
  precomputed `topK` for the node at the prefix.
- Optional per-user rerank against `user_recent` queries in Redis.

**Failure modes**
- Aggregator lag → stale suggestions, no break.
- Bad blob → blue/green rollback.
- Hot prefix → sub-shard or replicate.

**Trade-off summary**
1. Top-K at every node → O(prefix) reads.
2. Range shard → single-shard reads, hot range cost.
3. 10-min batch + 1-min fast tier → fresh-enough.
4. Blue/green swap → atomic visibility.
5. Personalization on top → easy to iterate.
6. CDN at edge → massive read absorption.

</div>

## Chapter 28 — Elevator pitch

> *"A trie with precomputed top-K at every node, range-sharded
> by first character across in-memory serving nodes per region.
> Reads are O(prefix length) — read the topK from the node at
> the prefix. CDN absorbs 85% of traffic; origin sees only the
> long tail. A streaming aggregator counts search events in a
> 7-day rolling window with daily decay, rebuilds the trie every
> 10 minutes, atomically blue/green swaps; a faster tier handles
> trending queries every minute. Personalization is a thin
> rerank layer on the user's recent queries."*

Recite that — the design is covered.
