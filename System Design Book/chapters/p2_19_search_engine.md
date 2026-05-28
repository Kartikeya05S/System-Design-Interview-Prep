# Search Engine

The repo's `SearchEngine` has the right LLD bones: an inverted index over a
`Tokenizer`, with `TFRankingStrategy` and `TFIDFRankingStrategy` plug-in
rankers. At Google or Elasticsearch scale you keep those bones — and add a
distributed shard model, a write pipeline that survives constant indexing,
and a relevance system that's mostly someone else's full-time job. This
chapter sketches the production shape.

## Step 1 — Scope and back-of-envelope

### Functional requirements

- **Ingest** documents (web pages, products, posts) and **index** them.
- **Query** with a multi-term string; return top-K results ranked by relevance.
- **Filters** on structured fields (date, category, region).
- **Suggestions** as a side effect (covered separately in the Autocomplete
  chapter).
- **Near-real-time freshness** — new documents searchable within seconds.

### Non-functional

- **Query latency** p99 under 200 ms for sub-second feel.
- **Scale to billions of documents.**
- **Eventually consistent** index — the document table is the source of
  truth; the index can lag.
- **Resilient to single-shard outages** — degraded relevance is acceptable;
  total search outage is not.

### Back-of-envelope

| Quantity | Estimate |
|---|---|
| Documents | 1B |
| Average doc size | 5 KB raw, ~1 KB indexable text |
| Unique terms (after stemming) | 5M |
| Postings per term (avg) | a few thousand |
| Total postings | ~5B entries |
| Index size on disk | ~500 GB compressed |
| Query QPS | 50K average, 200K peak |
| Indexing rate (steady) | 5K docs/sec; bursty spikes (e.g., crawl batches) |

The dominant operations are **per-shard query fan-out / merge** and a steady
indexing pipeline.

## Step 2 — High-level design

<pre class="diagram">
   ingest:
   doc source  ──▶ Ingest API ──▶ Kafka ──▶ Indexer ──▶ Index shards
                                                          (segments)

   query:
   client ─▶ LB ─▶ Query coordinator ─┬─▶ shard 1 ─┐
                                       ├─▶ shard 2 ─┤  scatter / gather
                                       ├─▶ shard 3 ─┤  → merge top-K
                                       └─▶ shard N ─┘
                                                  │
                                                  ▼
                                          response (top-K)
</pre>

This is the Elasticsearch / Solr / Vespa shape: a stateless coordinator
fans out a query to every shard, each shard returns its local top-K,
the coordinator merges into a global top-K. The math works because
*ranking compares scores; you can pick the global top from the union of
each shard's top*.

### API contract

```text
POST /index
  body: { docId, fields:{title, body, category, ...} }

GET /search
  query: q, filters, sort, page
  200:  { hits: [{docId, score, snippet}], total }
```

### Data structures: the inverted index

For each term, store a **postings list** — the documents containing it:

```text
term       posting list
─────────  ─────────────────────────────────────────
"design"   [{doc:3, tf:5, pos:[12, 88, 110]},
            {doc:11, tf:1, pos:[4]},
            {doc:42, tf:8, pos:[2, 9, 14, ...]}, ...]
"system"   [{doc:3, tf:7, ...}, {doc:42, tf:3, ...}, ...]
```

Each posting carries the **term frequency** (tf), the **positions** (for
phrase queries), and any per-doc payloads. The list is sorted by `docId` so
two postings lists can be intersected via merge-walk in linear time.

A **segment** is a self-contained inverted index over a slice of documents.
Indexers flush new segments periodically; merges combine small segments into
larger ones in the background. Segments are **immutable** — writes never
mutate existing files. This is the same property that makes Kafka fast.

## Step 3 — Deep dive

### 3a — Query execution in one shard

```text
1. Tokenize the query: "system design book"  → ["system","design","book"]
2. Fetch postings list for each term.
3. Intersect (AND) or union (OR) lists with a merge-walk.
4. For each surviving docId, compute the score:
       score = sum over terms (tf-idf or BM25(doc, term))
5. Keep a heap of top-K by score; return it.
```

The merge-walk is the key efficiency: postings sorted by docId let us advance
pointers in lock-step rather than scanning each list.

### 3b — BM25, the standard scoring function

TF-IDF is the textbook answer; **BM25** is what production systems actually
use. The intuition:

- A doc containing many copies of a rare term is *very* relevant.
- But that relevance **saturates** — going from 1 occurrence to 10 helps; from
  100 to 200 barely helps.
- Long documents get a small **length penalty** (otherwise a 10,000-word page
  beats a focused 500-word answer by sheer term-count).

The repo's `TFIDFRankingStrategy` is BM25's simpler cousin; swap it in via
the same Strategy interface. The plugin point doesn't change; the formula does.

### 3c — Sharding

Two flavors, and you'll likely use both:

| Sharding | What | When |
|---|---|---|
| **By document** | Each shard owns a slice of `docId`s and has a complete index over those docs. | Default — query goes to every shard. |
| **By term** | Each shard owns a slice of terms (postings list for that term lives there). | Niche; lets a query for a single term skip most shards but complicates intersections. |

**Document sharding** is the default. Adding shards adds throughput linearly;
the cost is that every query hits every shard.

Replication: each shard has N replicas (typically 3). The coordinator load-
balances among the in-sync replicas for read; indexing goes to the primary,
replicated to followers.

### 3d — Indexing pipeline

```text
new doc ─▶ ingest API ─▶ Kafka topic ─▶ indexer per shard ─▶ segment buffer ─▶ flush
                                                                              │
                                                                              ▼
                                                                          merge worker
```

Every shard runs:

- A **buffer** of recently-indexed documents (memtable).
- Periodic **flush** to a new on-disk segment (~every few seconds).
- A **merge** policy that periodically combines small segments into bigger
  ones (otherwise you'd be querying thousands of files).

Near-real-time search comes from also serving the buffer: a query reads
buffer + on-disk segments and merges results.

### 3e — Tokenization, stemming, synonyms

The indexer doesn't store raw words; it stores **terms** after a pipeline:

```text
raw text ─▶ tokenize ─▶ lowercase ─▶ stop-word removal
        ─▶ stemming (run → run; running → run; ran → run)
        ─▶ synonym expansion ("notebook" ≈ "laptop")
```

Two non-obvious rules:

- **Apply the same pipeline at index time and query time.** Otherwise the
  query and the document don't agree on what a term is.
- **Per-language pipelines.** English stemming is wrong for German; a
  language-detection step picks the right pipeline per document.

### 3f — Filters and structured queries

Real queries are "system design **books**" not "system design": we want a
genre filter intersected with a text match. Two approaches:

- **Filtered postings**: store category fields in the docs index; the
  coordinator includes a filter clause and shards reduce their candidate
  set before scoring.
- **Forward index for sorting/faceting**: in addition to the inverted index,
  store `(docId → {fields})` so we can sort by date, group by category, etc.

Most production engines (Elasticsearch, Solr) keep both an inverted index for
text and a columnar forward index for fields. The columnar layout is what
makes facets and sorts fast.

### 3g — Pagination — "deep paging" is the trap

A "page 1000" request asks each shard for its top-10,000 documents to merge,
then discards 99,990. **Use cursor pagination** (a `search_after` opaque token
that records the last result's sort key) to avoid this. The coordinator
resumes from the cursor on each shard, fetching one page at a time.

### 3h — Relevance is everyone's full-time problem

The single most important thing about search at scale is that **ranking is
data, not code**. Three layers:

- **Lexical match** (BM25) — the base.
- **Boosts and rules** — promote newer docs; demote duplicate spam.
- **Learning-to-rank** — a model trained on click-through and dwell-time data
  re-scores the top-N from BM25.

The Strategy interface in the repo is exactly the right abstraction:
production swaps ranking strategies often, often A/B-tests them, and rarely
agrees on "what's best" forever.

## Step 4 — Wrap up

### Bottleneck at 10× scale

10× docs → 10B. Per-shard size grows, segment merges grow, query fan-out
costs more. Mitigations:

- **More shards** (with replicas). Throughput scales; per-query fan-out grows
  too — coordinators must do efficient scatter-gather.
- **Tiered storage** — old segments to cheaper disks; only recent ones on
  fast SSD. Long-tail queries pay a small latency premium.

### Failure modes

| Failure | Mitigation |
|---|---|
| Shard replica down | Coordinator skips it; uses surviving replica(s); degraded if all down |
| Indexer lag | Buffered Kafka topic absorbs; near-real-time freshness suffers but no data lost |
| Bad analyzer push | Versioned analyzers; canary one shard before fleet rollout |
| Hot doc with millions of postings updates | Document sharded copy by doc; updates batch |
| Query of death (extremely expensive query) | Resource limits per query; circuit-break repeatedly slow queries from a tenant |

### What's out of scope

- **Crawler.** Different system; feeds documents into the ingest API.
- **Vector / semantic search.** Add an HNSW index alongside; hybrid rank.
- **Personalization beyond ranker features.** Becomes an ML serving problem.

### Trade-off summary

| Choice | Take | Pay |
|---|---|---|
| Document sharding | Linear write/read throughput | Every query hits every shard |
| Immutable segments + merges | Fast writes; reproducible reads | Disk/IO during merges; complexity |
| BM25 base + LTR rerank | Fast relevance + tunable | Two systems, two pipelines |
| Buffer + segment search | Near-real-time freshness | Coordinator combines |
| Cursor pagination | Avoid deep-page blowup | API contract change vs offsets |

<div class="revision" markdown="1">

**Revision card — Search Engine**

- **Inverted index** = term → postings list (sorted by docId).
- **Scoring:** BM25 by default — TF-IDF's robust cousin; can be swapped via
  the same Strategy interface as the repo.
- **Shard by document**: coordinator scatters query → gathers top-K from each
  shard → merges to global top-K. Replicate for read scale.
- **Immutable segments + background merges** = high-throughput indexing.
- **Same analyzer at index and query time** is the most common bug.
- **Cursor pagination**, not offset, to avoid deep-page blowup.
- **Production ranking is data + model**, not a static formula.

</div>
