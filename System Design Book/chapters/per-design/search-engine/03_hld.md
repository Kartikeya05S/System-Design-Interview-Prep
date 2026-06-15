# Part III — High-Level Design

The LLD was one process with a HashMap-based inverted index.
Production search is sharded across nodes, each storing immutable
segment files (LSM-style), with a coordinator scattering queries
and gathering results.

Alex Xu's four steps.

## Chapter 11 — Step 1 recap

From Part I:
- 1B documents; 1 TB indexed corpus; 50K queries/sec peak.
- 5-20K docs/sec indexing rate.
- Per-shard ~50K query req/sec.
- 200 ms p99 query latency budget.

Dominant qualities: **read-heavy, eventually-consistent,
scatter-gather, near-real-time-indexing**.

## Chapter 12 — Step 2: propose the design

### 12.1 The architecture

<pre class="diagram">
                              INDEXING PIPELINE
                              ─────────────────
   new doc ─▶ Ingest API ─▶ ┌───────────────────┐
                            │ Kafka: doc-events │
                            │ partitioned by    │
                            │ doc_id            │
                            └────────┬──────────┘
                                     │
                  ┌──────────────────┼──────────────────┐
                  ▼                  ▼                  ▼
            ┌──────────┐       ┌──────────┐      ┌──────────┐
            │ Shard 1   │       │ Shard 2  │      │ Shard 3  │
            │ Indexer   │       │ Indexer  │      │ Indexer  │
            │  memtable │       │ memtable │      │ memtable │
            │  flushes  │       │ flushes  │      │ flushes  │
            │  ↓        │       │  ↓       │      │  ↓       │
            │  segments │       │ segments │      │ segments │
            │  merge ↻  │       │ merge ↻  │      │ merge ↻  │
            └──────────┘       └──────────┘      └──────────┘

                              QUERY PIPELINE
                              ──────────────
   user query ─▶ Coordinator ─┬─▶ Shard 1 ─┐
                               ├─▶ Shard 2 ─┤  scatter (in parallel)
                               ├─▶ Shard 3 ─┤  each returns top-K
                               └─▶ Shard N ─┘
                                              ▼
                                    Merge to global top-K
                                              ▼
                                    Ranker (BM25 + LTR rerank)
                                              ▼
                                    Hydrate snippets (cached)
                                              ▼
                                    Return top-K to user
</pre>

**Reading the diagram.** Two pipelines:

**Indexing pipeline (top):**
1. Documents arrive at ingest API.
2. Routed to Kafka partition by doc_id (so all updates for a doc
   land on the same partition / shard).
3. Per-shard indexer consumes; writes to in-memory memtable.
4. Memtable periodically flushes to a new on-disk segment file.
5. Background merge consolidates small segments into larger ones.

**Query pipeline (bottom):**
1. Query arrives at the coordinator.
2. Coordinator fans out **to every shard in parallel**.
3. Each shard returns its local top-K (from buffer + segments).
4. Coordinator merges all shards' top-K into a global top-K.
5. **Ranker reranks** the top candidates with BM25 + a learned
   model (LTR).
6. **Snippets hydrated** (often from cache).
7. Returned to user.

The asymmetry — continuous indexing vs scatter-gather query — is
the design's structural choice.

### 12.2 API contract

```text
POST /v1/index/{doc_id}
  body: { title, body, fields: {...} }
  → 202 Accepted (async ingestion)

DELETE /v1/index/{doc_id}
  → 202

GET /v1/search?q={query}&filters=...&sort=...&cursor=...
  → 200 {
       hits: [{docId, score, snippet, fields}],
       total: <approximate>,
       nextCursor: <opaque>
    }
```

**Indexing returns 202 immediately** — the actual indexing
happens async via Kafka. The doc is searchable within a few
seconds of acknowledgment.

### 12.3 Data model

```text
documents (source of truth, separate DB)
  doc_id, title, body, fields, created_at, updated_at

inverted_index (per shard, on disk)
  segment files:
    00000000000000000000.idx        ← inverted index
    00000000000000000000.fwd        ← forward index (for sort/facet)
    00000000000000000000.bloom      ← bloom filter per term
    00000000000000000000.metadata   ← schema, stats

forward_index (per shard, on disk)
  doc_id → {fields, raw_text_snippet_window}

bloom_filter (per segment)
  small bit-array; "is this term possibly in this segment?"
```

**Three storage decisions:**
1. **Inverted index is the dominant structure** — term to postings.
2. **Forward index** for sort and facet (column-store style).
3. **Bloom filter per segment** skips segments where the term
   definitely isn't.

## Chapter 13 — Step 3: Deep dive — sharding

### 13.1 Sharding by document

**Default**: each document belongs to one shard, decided by
`hash(doc_id) % N`. The shard holds the complete inverted index
over its slice of documents.

| Pros | Cons |
|---|---|
| Linear indexing throughput | Every query hits every shard |
| Per-shard write throughput | Coordinator does N-way merge |
| Easy to add shards (re-shard subset) | More shards → more coord cost per query |

### 13.2 The alternative: sharding by term

Each shard owns a slice of terms. Query for "system" goes only to
the shard owning "s*". Sounds attractive for single-term queries;
breaks for multi-term:

- "system design" hits two shards; intersection requires shipping
  postings between shards.

**Document-sharding wins** because the natural query is
multi-term.

### 13.3 Replication

Each shard has 2-3 replicas. Writes go to primary; reads can hit
any replica. Standard leader-follower.

Each shard is a small cluster of its own. Total: N shards × 3
replicas = 3N nodes.

## Chapter 14 — Step 3: Deep dive — segment files (LSM-style)

### 14.1 Why immutable segments

Writes to an inverted index are awkward: adding a doc requires
appending to many postings lists. **Mutable on-disk structures
are slow** for this.

Solution: **write to memory; flush to disk as immutable segments**.
The segment file is the *complete* inverted index over the docs
in that segment.

```text
new docs arrive → memtable in RAM
       │ memtable fills up (e.g., 64 MB)
       ▼
flush to disk:
       create segment file with complete inverted index
       over the buffered docs.
       memtable is reset.
       │
       ▼
periodically:
       merge several small segments into a larger one.
       (background; doesn't block writes)
```

### 14.2 Query across segments

A shard's data lives across **many segments** + the current
memtable. A query must check **all** of them:

```text
query "system design":
  for each segment:
     intersect("system", "design") in this segment → partial top-K
  intersect("system", "design") in memtable     → partial top-K
  merge all partials → shard top-K
```

**Bloom filter optimization**: each segment has a Bloom filter of
its terms. If the filter says "definitely not here," skip the
segment. Saves enormous I/O.

### 14.3 Merge policy

Small segments accumulate; queries get slower (more files to
read). Background **merge worker** consolidates:

```text
strategy: tiered merging
  level 0: many small segments (recently flushed)
  level 1: a few medium segments (merged level 0)
  level 2: one large segment (merged level 1)
  ...
```

Merging is **expensive** (read + sort + write) but happens off the
query path. Tune to balance segment count vs merge throughput.

### 14.4 Deletes via tombstones

Segments are **immutable**, so we can't delete a doc from one.
Instead, write a **tombstone** to the next segment:
- Query filters out docs whose tombstone is in a later segment.
- Merge eventually purges tombstoned docs from compacted segments.

This is the **LSM-tree pattern**, used by Elasticsearch's Lucene
segments, Cassandra's SSTables, RocksDB.

## Chapter 15 — Step 3: Deep dive — query execution

### 15.1 Within one shard

```python
def shard_query(query_tokens, top_k=100):
    segments = load_segments()
    partials = []

    for segment in segments:
        # Bloom check first
        if any(not segment.bloom.contains(term) for term in query_tokens):
            continue   # term definitely not in this segment

        # Get postings lists for each term in this segment
        postings = [segment.postings(term) for term in query_tokens]

        # Intersect (or union) by walking sorted docId pointers
        matching_docs = intersect_or_union(postings)

        # Score each matching doc
        scored = [(doc, bm25(doc, query_tokens, segment.stats))
                   for doc in matching_docs]

        # Keep top-K from this segment
        partials.append(heapq.nlargest(top_k, scored, key=lambda x: x[1]))

    # Merge all segments' top-K into shard's top-K
    return heapq.merge(*partials, key=lambda x: -x[1])[:top_k]
```

**Three steps**: bloom-check, intersect, score+top-K-per-segment.
The whole thing runs in parallel across segments within a shard.

### 15.2 Coordinator scatter-gather

```python
def coordinator_query(query, top_k=20):
    shards = list_shards()

    # Scatter: ask every shard for its top-K (oversized)
    per_shard_top_k = parallel_call(
        shards,
        lambda s: s.query(query, top_k=top_k * 2)
    )

    # Gather: merge into global top-K
    global_top = heapq.nlargest(
        top_k * 2,
        flatten(per_shard_top_k),
        key=lambda x: x[1]
    )

    # Rerank: LTR model scores top candidates
    reranked = ltr_model.score(global_top, query, user_context)
    final = sorted(reranked, key=lambda x: -x[1])[:top_k]

    # Hydrate snippets
    return [hydrate(doc) for doc in final]
```

**Why `top_k * 2`**: a doc might rank top-K globally but not in any
single shard's top-K. Oversample to avoid missing them.

## Chapter 16 — Step 3: Deep dive — ranking + LTR

### 16.1 BM25 as the base

```text
BM25(doc, query) =
   Σ over terms in query:
     IDF(term) × (tf × (k+1)) / (tf + k × (1 - b + b × dl/avgdl))

   where:
     IDF(term) = log((N - df + 0.5) / (df + 0.5) + 1)
     tf         = term frequency in doc
     dl         = doc length
     avgdl      = average doc length
     k, b       = tuning constants (typically k=1.2, b=0.75)
```

**Three improvements over TF-IDF**:
1. **TF saturation** — going from 1 to 10 occurrences helps; 10 to
   100 barely helps.
2. **Length normalization** — long docs get a penalty (otherwise
   a 10,000-word doc beats a focused 500-word answer).
3. **Better IDF formula** — handles the "rare term" case smoothly.

### 16.2 Learning to Rank (LTR)

After BM25 produces top-100, an **ML model** reranks them with
many features:
- BM25 score
- Click-through rate (historical, for the query)
- Doc freshness
- Personalization (user profile)
- Quality signals (spam, link analysis)
- Field-level matches (title vs body)

**Model**: typically gradient boosting (LambdaMART) or a neural
network. Trained offline on labeled clickstream data.

**Architectural fit**: BM25 is the candidate generator (top-100);
LTR is the reranker (top-20). Two-stage is fast because LTR runs
on 100 candidates, not on the millions of corpus docs.

## Chapter 17 — Step 3: Deep dive — pagination

The naive `?page=10` means each shard returns its top-1000, the
coordinator merges, takes the 91-100th. **Deep paging is
expensive.**

The standard answer: **cursor pagination**.

```text
GET /v1/search?q=...&cursor=<opaque>&limit=20

cursor = encoded(last_doc_id, last_score, query_hash)
```

The coordinator passes the cursor to each shard:
"return your next top-20 where (score, doc_id) > (last_score,
last_doc_id)". Each shard skips ahead via its score index.

No need to materialize earlier pages. **Constant cost per page**
regardless of depth.

## Chapter 18 — Step 4: Wrap up

### 18.1 At 10× scale

10× = 10B docs; 500K queries/sec. More shards (~200); same
shape. Coordinator load grows (~10× the fan-out cost).

### 18.2 At 100× scale

Coordinator becomes the bottleneck. Solution: **tiered
coordinators** — first-level coordinators fan out to regional
sub-clusters; second-level merges across regions. Two-level
scatter-gather.

### 18.3 Failure modes

| Failure | Mitigation |
|---|---|
| Shard primary down | Replica takes over (~30s) |
| One shard slow | Coordinator returns partial results; degraded UX |
| Indexing pipeline lag | New docs delayed; existing search unaffected |
| Bad analyzer push | Versioned analyzers; canary one shard before fleet |
| Hot doc with millions of postings | Document sharded; updates batched |
| Query of death | Per-query resource limits; circuit-break recurrent offenders |

### 18.4 What's out of scope

- **Crawler** (separate system).
- **Vector / semantic search** (hybrid layer; HNSW index alongside).
- **Personalization beyond LTR features.**

### 18.5 Trade-off summary

| Choice | Take | Pay |
|---|---|---|
| Document sharding | Linear throughput | Every query hits every shard |
| Immutable segments | Fast writes; concurrent reads safe | Compaction overhead |
| Bloom filters per segment | Skip irrelevant segments | Small extra memory |
| BM25 + LTR rerank | Fast relevance + tunable | Two systems, two pipelines |
| Buffer + segment search | Near-real-time freshness | Coordinator combines |
| Cursor pagination | Avoid deep-page blowup | API contract change vs offsets |
| Scatter-gather to every shard | Simple | Coordinator cost scales with shard count |
