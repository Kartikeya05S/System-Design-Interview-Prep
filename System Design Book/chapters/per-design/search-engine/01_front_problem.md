<div class="title-page">
<div class="title">Search Engine</div>
<div class="subtitle">A Complete System Design — LLD to Production HLD (Google / Elasticsearch)</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

A search engine takes a multi-word query and returns the most
relevant documents in milliseconds — across billions of indexed
pages. The architecture has been refined over four decades into a
small set of techniques: **inverted indexes** for fast keyword
lookup, **BM25** for ranking, **scatter-gather** for distribution
across shards, and **immutable segments** with background merges
for high-throughput indexing.

This book takes a search system from the LLD (the repo's
`SearchEngine` with `InvertedIndex` + pluggable ranking strategies)
to the production architecture serving billions of queries against
a 1B-document corpus — Google Search, Elasticsearch, Solr, Vespa.

Two ladders:

- **The LLD ladder.** Document tokenizer, inverted index with
  postings lists, query intersection, TF-IDF / BM25 ranking
  strategies.
- **The HLD ladder.** Document-sharded clusters with scatter-gather
  queries; immutable segment files with periodic merges (LSM-tree
  storage); per-shard Bloom filters; CDC-fed index updates; ranker
  + LTR rerank pipeline.

Alex Xu's 4-step framework for the HLD half.

# Part I — The Problem

## Chapter 1 — What a search engine actually does

The user types `"system design book"` and expects, in under 200 ms:

```text
1. "Designing Data-Intensive Applications" — Martin Kleppmann
2. "System Design Interview" — Alex Xu
3. "The System Design Interview's Companion" — Alex Wu
4. ...
```

What just happened in 200 ms across a billion documents:

1. **Tokenize** the query: `["system", "design", "book"]`.
2. **Look up** the postings list for each term.
3. **Intersect** (AND) or **union** (OR) the lists.
4. **Score** each candidate document.
5. **Sort** by score; return top-K.
6. **Hydrate** the top results with snippets, metadata.

The hard parts:

- **Postings list intersection** must be fast — millions of
  documents per term, intersection in milliseconds.
- **Scoring** must be deterministic and tunable. BM25 is the
  standard; ML rerank on top is what makes modern search.
- **Indexing** must keep up with continuous document ingestion
  while serving queries.
- **Sharding** is mandatory — one index doesn't fit one box.

### Where search lives

```text
                          INDEXING PIPELINE
                          ─────────────────
   new document ─▶ Ingest API ─▶ ┌────────────┐
                                  │ Kafka:     │
                                  │ doc-events │
                                  └────┬───────┘
                                       │
                                       ▼
                                  ┌────────────┐
                                  │ Indexer    │ per-shard;
                                  │ workers    │ writes to memtable;
                                  └────┬───────┘ flushes to segments
                                       │
                                       ▼
                                  ┌────────────┐
                                  │ Segment    │ immutable files;
                                  │ files      │ periodic merge
                                  └────────────┘

                          QUERY PIPELINE
                          ──────────────
   user query ─▶ Coordinator ─┬─▶ Shard 1 ─┐
                               ├─▶ Shard 2 ─┤  scatter
                               ├─▶ Shard 3 ─┤
                               └─▶ Shard N ─┘
                                                ▼
                                          merge top-K per shard
                                                ▼
                                          Ranker (BM25 + LTR)
                                                ▼
                                          Hydrate snippets
                                                ▼
                                          return top-K
```

**Reading the diagram.** Two pipelines:

- **Indexing path (top):** Documents flow continuously from
  ingest, are partitioned to shards via Kafka, processed by
  per-shard indexers writing to immutable segments.
- **Query path (bottom):** A coordinator scatters the query to
  every shard; each shard returns its local top-K; coordinator
  merges into the global top-K; ranker reranks; results
  hydrated.

The asymmetry — continuous high-throughput indexing vs
sub-200ms query latency — is what makes the design interesting.

## Chapter 2 — Clarifying requirements (Alex Xu, Step 1)

### Functional requirements

**Must-have**
- **Ingest** documents and update the index.
- **Query** with multi-term strings; return top-K ranked by
  relevance.
- **Filters** on structured fields (date, category, region).
- **Near-real-time freshness** — new documents searchable within
  a few seconds.

**Should-have**
- **Cursor pagination** for "next page" without scanning the
  whole result set.
- **Faceted search** ("show me 10 results, also tell me how many
  in each category").
- **Multiple languages** — per-language tokenization.

**Out of scope**
- Building the crawler (separate system).
- Personalization (a separate ML problem).
- Semantic / vector search (often a hybrid layer on top).

### Non-functional requirements

| Quality | Target |
|---|---|
| **Query p99 latency** | < 200 ms |
| **Indexing freshness** | < 5 sec from doc arrival to searchable |
| **Throughput** | 50K queries/sec; 5K docs/sec indexed |
| **Availability** | 99.95% on query |
| **Consistency** | Eventually consistent on index |
| **Scale** | 1B documents; ~500 GB indexed corpus |

Two dominant qualities:

> *"This is a read-heavy, eventually consistent, sharded
> document store with sub-200ms scatter-gather queries and
> near-real-time indexing."*

Memorize: **read-heavy, eventually-consistent, scatter-gather,
near-real-time-indexing**.

### Assumptions

1. **Documents arrive as JSON** (id, title, body, fields).
2. **The source of truth** is a separate document DB; we index
   a copy.
3. **Tokenization** is per-language; we know each doc's language.
4. **Updates and deletes** are at the document level (no
   per-field updates).

### Out of scope

| Excluded | Why |
|---|---|
| Crawler | Separate system (Web Crawler book) |
| Personalization | ML problem; tier on top |
| Vector / semantic search | Hybrid layer; out of base design |
| Schema migration | Re-index workflow; ops topic |

## Chapter 3 — Back-of-envelope estimation

### The first number: index size

```text
documents             = 1,000,000,000
avg indexable text   = ~1 KB per doc
unique terms (post-tokenization) ≈ 5,000,000
postings entries (term -> doc list) ≈ 5,000,000,000

raw text storage     ≈ 1 TB
inverted index       ≈ ~500 GB (compressed)
+ forward index (for sort/facet)  ≈ ~500 GB
total per index copy ≈ 1 TB
```

**~1 TB per index copy.** Sharded across ~20 nodes.

### The second number: query throughput

```text
queries / sec average = 10,000
peak factor (3-5×)    → 50,000/sec

per-shard QPS:
   (50K queries × every shard) = 1M intra-cluster reqs/sec
   distributed across 20 shards = ~50K per shard
```

**Each shard handles ~50K req/sec internally.** Within reach for a
modern indexed store.

### The third number: indexing rate

```text
new documents / sec  = 5,000
peak                 = 20,000
```

**5-20K docs/sec.** Continuous; handled by per-shard indexers
writing to memtables and flushing to segments.

### The fourth number: latency budget

```text
200 ms total query budget breakdown:
   network round trip (client → coordinator)   ~10 ms
   coordinator fan-out + gather                 ~50 ms
   per-shard query (parallel)                   ~80 ms
   ranker rerank (LTR)                          ~30 ms
   snippet hydration                            ~20 ms
   network return                               ~10 ms
                                       total   200 ms p99
```

**Tight budget**; everything must be fast.

## Chapter 4 — One sentence

> *"We're building a search engine: 1B documents sharded across
> ~20 nodes; each shard holds immutable segment files (LSM-style)
> with inverted indexes; coordinator scatter-gathers queries
> across all shards, merges top-K, then BM25-then-LTR reranks
> the top candidates before hydrating snippets and returning."*
