# Part IV — Operations

## Chapter 19 — Failure modes in detail

### 19.1 Shard slow on tail query

**Scenario.** One shard has a slow disk; queries hitting it are
5× slower than the others. The coordinator waits for it.

**Detection.** Per-shard p99 latency metric; outlier shard.

**Mitigation:**
1. **Coordinator timeout** per shard — say 150ms.
2. **Partial results** returned with a "search may be incomplete"
   flag.
3. **Hedged requests**: coordinator sends to two replicas of slow
   shard; uses whichever returns first.

The user gets a result; quality degrades briefly until the slow
shard is fixed.

### 19.2 Indexing pipeline backpressure

**Scenario.** A batch of 10M docs is uploaded. Indexers can only
process 5K/sec; lag grows to hours.

**Detection.** Per-shard indexer lag rising.

**Mitigation:**
1. **Auto-scale indexer workers**.
2. **Rate-limit ingest** to manageable level.
3. **Communicate freshness gap** to upstream services.

Existing searches unaffected (immutable segments); new docs just
take longer to appear.

### 19.3 Bad LTR model push

**Scenario.** A new LTR model is deployed; results get notably
worse. CTR drops.

**Detection.** A/B test or canary metrics.

**Mitigation:**
1. **Model versioning**; rollback flag.
2. **Canary deploy** (1% of traffic) for new models.
3. **Fallback to BM25-only** if LTR errors out.

## Chapter 20 — Monitoring

### 20.1 Golden signals

| Signal | Threshold |
|---|---|
| Query p99 latency | < 200 ms |
| Indexing freshness (write to searchable) | < 5 s |
| Per-shard p99 query latency | < 100 ms |
| Per-shard merge throughput | balanced |
| LTR rerank latency | < 50 ms |

### 20.2 Per-shard metrics

| Metric | Why |
|---|---|
| Segments per shard | Too many → query slow |
| Memtable size | Flush threshold |
| Bloom filter hit rate | Effectiveness |
| Replication lag | Stale-read window |
| Per-query CPU | Identify expensive queries |

## Chapter 21 — Capacity planning

### 21.1 Scale drivers

| Component | Driver | When to scale |
|---|---|---|
| Number of shards | Total doc volume | Per-shard storage > 60% |
| Replicas per shard | Query QPS | Per-replica CPU > 60% |
| Indexer workers | Doc-ingest rate | Lag rising |
| Merge workers | Segment accumulation | Segment count > N |
| Ranker / LTR service | Query rate | Inference latency > 50ms p99 |

### 21.2 Cost

At 1B docs, 50K queries/sec peak:

| Component | $/month |
|---|---|
| Shard cluster (20 shards × 3 replicas = 60 nodes) | ~$150K |
| Indexer workers | ~$10K |
| Coordinator pods | ~$15K |
| LTR ranker service | ~$50K (GPU inference) |
| Kafka cluster | ~$10K |
| **Total** | **~$235K/month** |

Per-query cost: **~$0.000054**.

# Part V — Comparison and Revision

## Chapter 22 — How real systems are built

### 22.1 Elasticsearch / Lucene

The reference for open-source search:
- **Lucene** is the core library — implements segments, postings,
  scoring.
- **Elasticsearch** wraps it with distribution, REST API,
  cluster coordination.
- **Per-shard Lucene index** with immutable segments + merges.
- **BM25 default; LTR plugins available.**

### 22.2 Google Search

The largest at scale:
- **Multi-tier indexing** (web crawl → indexed → searchable).
- **Mountain View → regional caches** for global latency.
- **Heavy LTR** — RankBrain (neural), BERT, MUM.
- **Custom hardware** (TPUs for inference).

### 22.3 Vespa

Yahoo's open-source search engine:
- **Same architecture pattern** as Elasticsearch.
- **Native LTR support**.
- **Vector search** integrated for hybrid.

### 22.4 What the patterns reveal

- **Inverted index + scatter-gather** is universal.
- **Immutable segments + LSM merging** is universal.
- **BM25 + LTR** is the modern default.
- **Coordinator architecture** is universal.

## Chapter 23 — Interview cheat sheet

A 45-minute answer:

### Minutes 0–5: clarify
- "Multi-term query → ranked top-K; sub-200ms; near-real-time
  indexing."
- "Eventually consistent; read-heavy; sharded."
- "Scale: 1B docs, 50K queries/sec peak."

### Minutes 5–10: back-of-envelope
- "1 TB indexed; sharded across ~20 nodes."
- "Per-shard ~50K req/sec."
- "200ms p99 budget; ranker adds ~30ms."

### Minutes 10–25: high-level design
- Draw: ingest → Kafka → per-shard indexers → segment files.
- Draw: query → coordinator scatter → shards return top-K →
  merge → ranker → hydrate.
- Document sharding (not term sharding).

### Minutes 25–40: deep dives
- **Inverted index** with postings lists sorted by docId.
- **Immutable segments + LSM merging** for high-throughput
  indexing.
- **Bloom filters per segment** to skip irrelevant ones.
- **BM25 + LTR rerank** — two-stage scoring.
- **Cursor pagination** to avoid deep-page blowup.

### Minutes 40–45: wrap up
- 10× scale → more shards.
- 100× scale → tiered coordinators; per-region clusters.
- Failures: slow shard → hedged requests; bad LTR → rollback;
  indexing lag → auto-scale.
- Out of scope: crawler, vector search.

### What earns "great" vs "good"
- **Naming BM25** (not just TF-IDF).
- **Immutable segments + tombstones**.
- **Bloom filters per segment**.
- **Document sharding** + scatter-gather (not term sharding).
- **Two-stage BM25 + LTR**.
- **Cursor pagination** explicitly.

## Chapter 24 — Revision card

<div class="revision" markdown="1">

**Revision card — Search Engine**

**Three numbers**
- 1B docs; ~1 TB indexed corpus.
- 50K queries/sec peak; per-shard ~50K req/sec.
- 200ms p99 query budget.

**LLD**
- 3 structures: Document, InvertedIndex (term → postings list),
  Posting (docId, tf, positions).
- **Strategy** for ranking (TF → TF-IDF → BM25).
- Tokenize: lowercase + strip + stopword + (stem in production).
- Search: union postings → score each candidate → sort top-K.

**HLD architecture**
- **Document-sharded** by hash(doc_id); ~20 shards.
- **Each shard**: immutable segment files (LSM-style); memtable
  buffers new writes; flushes; merge worker compacts.
- **Bloom filter per segment** to skip irrelevant ones.
- **Coordinator** scatter-gathers to every shard in parallel;
  each returns top-K (oversampled); merges to global top-K.
- **Two-stage ranking**: BM25 (candidate generation), LTR
  (rerank top-100).
- **Cursor pagination** for deep pages.
- **Deletes via tombstones** (immutable segments).

**Failure modes**
- Slow shard → coordinator timeout + hedged requests.
- Indexing lag → auto-scale indexer workers.
- Bad LTR → rollback to BM25.

**Trade-off summary**
1. Document sharding → linear write/read throughput.
2. Immutable segments → fast writes, safe concurrent reads.
3. Bloom filters → skip segments early.
4. BM25 + LTR → fast + tunable.
5. Buffer + segment search → near-real-time freshness.
6. Cursor pagination → avoid deep-page cost.

</div>

## Chapter 25 — Elevator pitch

> *"Each document is sharded by hash(doc_id) across ~20 nodes;
> each shard holds immutable segment files (LSM-style) with an
> inverted index per segment plus a Bloom filter. New writes
> go to a memtable that periodically flushes to a new segment;
> background workers merge small segments into large ones. A
> query is scatter-gathered by a coordinator: each shard returns
> its top-K (oversampled, computed via BM25); coordinator merges
> the global top-K; an LTR model reranks the top candidates;
> hydration fetches snippets. Deletes are tombstones; merges
> eventually purge. Cursor pagination avoids deep-page blowup."*

Recite that — the design is covered.
