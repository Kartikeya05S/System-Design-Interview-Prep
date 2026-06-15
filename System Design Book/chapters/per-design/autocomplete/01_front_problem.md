<div class="title-page">
<div class="title">Search Autocomplete</div>
<div class="subtitle">A Complete System Design — LLD to Production HLD (Typeahead)</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

You type "sys" and the dropdown shows: *system design*, *system
design interview*, *systemd*, *sysadmin*, ranked by what's popular
right now. At Google scale that dropdown appears in **under 100 ms**
across a billion users. The architecture behind it is small but
beautifully tuned — a **trie** with precomputed top-K answers at
every node, fed by a slow batch ranking pipeline, served from
in-memory shards through a CDN.

This book walks the design from the in-process LLD (a Java `Trie`
with `searchPrefix`) up to the production system serving sub-100ms
suggestions at 350K req/sec.

Two ladders:

- **The LLD ladder.** A `Trie`, `TrieNode`, `AutocompleteService`
  with frequency tracking and a `searchPrefix(prefix, k)` API.
- **The HLD ladder.** Range-sharded trie clusters, a batch
  aggregator that rebuilds the trie every few minutes, an atomic
  blue/green swap, CDN edge caching, per-locale tries,
  personalization layers, and PII filters.

Alex Xu's 4-step framework for the HLD half; the 6-step LLD
playbook for the LLD half.

# Part I — The Problem

## Chapter 1 — What autocomplete actually does

Three keystrokes in, the system needs to:

```text
input:     s
suggest:   ['system design', 'spotify', 'soccer', 'sale', 'snapchat',
            'samsung', 'season', 'shopping', 'sports', 'south africa']

input:     sy
suggest:   ['system design', 'syria', 'sydney', 'symptoms', ...]

input:     sys
suggest:   ['system design', 'system design interview', 'systemd',
            'sysadmin', ...]

input:     system
suggest:   ['system design', 'system design interview', 'system of
             a down', 'system update', ...]
```

The product UX has three properties:

1. **Latency budget < 100 ms p99.** Users type faster than that.
   A slow dropdown is worse than no dropdown.
2. **Top-K ranked, not all matches.** Showing 10,000 phrases
   starting with "s" is useless; showing the 10 most popular is
   the product.
3. **Ranking blends signals.** Popular phrases dominate; trending
   phrases get a boost; personalized phrases for the specific user
   surface.

### Why this is hard

Naively, "find all phrases starting with prefix X" is a prefix
match — easy. The hard part:

- **Top-K, ranked, in under 100 ms.** At every keystroke. For
  *every* user. Globally.
- **New trending queries** ("oscars 2026") must appear within
  a minute, not a day.
- **Personalization** can't bottleneck the global ranking.

The architecture answers all three with one structural trick:
**precompute the top-K at every trie node** so query time is O(prefix
length), not O(matches × log K).

### Where autocomplete lives

```text
   user typing ─▶ CDN ─▶ Edge cache ─▶ Autocomplete service ─▶ Trie shard
                  │                                              (in memory)
                  │
                  ▼
              ~90% absorbed here
              for popular prefixes

   user actually searches ─▶ Search ─▶ event ─▶ Kafka ─▶ Aggregator
                                                            │
                                                            ▼
                                                    Rebuilds trie shards
                                                    every ~10 min
```

**Reading the diagram.** Two paths that meet only at the user's
keystroke.

- **Read path (top):** Each keystroke hits the CDN; popular
  prefixes return immediately from edge cache. Cache misses go to
  the autocomplete service, which routes to the trie shard owning
  the prefix range and reads its precomputed top-K.
- **Write path (bottom):** Real searches (not just typing) generate
  events on Kafka. A batch aggregator counts them every ~10
  minutes, recomputes the trie with new rankings, and the serving
  tier blue/green swaps to the new trie.

This **slow-write-fast-read asymmetry** is the structural choice
that lets autocomplete work at scale.

## Chapter 2 — Clarifying requirements (Alex Xu, Step 1)

### Functional requirements

**Must-have**

- Given a **prefix**, return the **top-K suggestions** sorted by
  relevance.
- Suggestions reflect **recent** popularity (not just all-time).
- **Locale-aware** — Hindi prefixes return Hindi suggestions; same
  for every language.

**Should-have**

- **Personalization** — the user's recent queries influence
  rankings.
- **Quality filtering** — profanity / adult content removed.
- **Privacy filtering** — phone numbers, SSNs, emails never
  surface.

**Nice-to-have (out of scope)**

- **Spell correction** ("did you mean..."). Separate problem
  (edit-distance).
- **Semantic understanding** ("nearby" awareness). Different
  problem class.
- **Voice input** — speech-to-text first; this is text-only.

### Non-functional requirements

| Quality | Target |
|---|---|
| **Latency** | p99 < 100 ms |
| **Read QPS** | 350,000 average / 1M peak |
| **Eventually consistent ranking** | Trending queries appear within 1–2 min |
| **Freshness** | New phrases (never-seen-before queries) appear within ~10 min |
| **Global** | Serve from the nearest region; per-region indexes |
| **Quality** | No profanity / no PII in suggestions |

Two dominant qualities:

> *"This is a read-heavy, latency-critical system serving
> precomputed top-K answers with eventually consistent rankings."*

Memorize: **read-heavy, latency-critical, precomputed, eventually-
consistent**.

### Assumptions

1. **The data source is search events** — actual user searches,
   not arbitrary text.
2. **Locale is supplied** by the user's app/browser.
3. **Personalization signals exist** in a separate user-features
   store; we read them but don't compute them here.
4. **Phrases are short** — average 20 chars; max 100.
5. **Storage per region is acceptable** — a 30 GB trie is fine
   per region.

### Out of scope

| Excluded | Why |
|---|---|
| Spell correction | Different problem (edit distance) |
| Federated search across regions | Each region serves its own |
| Building the ranking model | We use the score; training is offline |
| Real-time analytics on what users typed | Separate analytics system |

## Chapter 3 — Back-of-envelope estimation

### The first number: read QPS

```text
DAU                          = 500,000,000
searches per user per day    = 10
keystrokes per search        = 6 (typed)
autocomplete calls per day   = 500M × 10 × 6 = 30,000,000,000
avg per second              ≈ 30B / 86,400 ≈ 350,000/sec
peak factor (3×)              ≈ 1,000,000/sec
```

**~1M autocomplete reads/sec at peak.**

### The second number: cache hit rate

Most users type **the same prefixes** (Zipfian distribution). A
prefix like "s" or "sys" gets billions of hits/day. The CDN
absorbs the head:

```text
CDN hit rate (popular prefixes)      = 85-95%
Origin QPS (cache miss)               = 100K-150K/sec
```

The autocomplete service sees roughly **150K req/sec peak** —
serious but tractable.

### The third number: trie storage

```text
unique searched phrases  = 50,000,000
avg phrase length        = 20 chars
storage per node         ≈ 30 B (children map overhead + payload)
total trie nodes         ≈ 50M × 20 = 1,000,000,000
total memory             ≈ 30 GB (raw)
+ top-K per node × K=10 × ~30B per entry
                        ≈ 1B × 300 B = 300 GB total
```

**~300 GB per trie copy**, augmented with top-K at every node.
Per-region; doable but not on one box. Sharded across ~10 nodes
per region.

### The fourth number: build cost

```text
search events per minute = 30,000,000,000 / (24 × 60) ≈ 21M/min
new phrases to update    ≈ 10K/min
aggregator pipeline runs every 10 min:
   reads 210M events; updates ~100K nodes' top-K
```

**Aggregator runs every 10 minutes** as a streaming/batch job.
Output is the new trie or a diff to apply.

### What the numbers tell us

- **Reads are 1M/sec at peak** — CDN absorbs most.
- **Storage is moderate** — 300 GB per region.
- **Build is batch** — slow writes, fast reads.
- **Per-locale indexes** are mandatory (otherwise different
  language suggestions pollute each other).

## Chapter 4 — One sentence

> *"We're building a 1M/sec autocomplete service with a
> precomputed-top-K trie sharded by first character, served from
> in-memory edge nodes through a CDN, rebuilt every 10 minutes by
> a streaming aggregator, per-locale, per-region, with a thin
> personalization layer."*
