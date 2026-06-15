# Part III — High-Level Design

The LLD was one process. Production is a distributed crawler
fetching billions of pages per month, with per-host politeness
enforced across a fleet.

Alex Xu's four steps.

## Chapter 11 — Step 1 recap

From Part I:
- 20K fetches/sec cluster-wide; 5 PB content storage.
- 100B URL dedup state via Bloom filter (~1 TB total).
- Per-host politeness; robots.txt compliance.
- Re-crawl on importance × volatility schedule.

Dominant qualities: **producer-consumer, polite, Bloom-dedup,
prioritized**.

## Chapter 12 — Step 2: propose the design

### 12.1 The architecture

<pre class="diagram">
   ┌──────────────┐    ┌─────────────────────────────┐
   │ Seed list /  │ ─▶ │ URL Frontier service         │
   │ recrawler    │    │  ┌──────────┐                │
   └──────────────┘    │  │ Priority │  high-level    │
                       │  │ queues   │  priorities    │
                       │  │ (5+)     │                │
                       │  └────┬─────┘                │
                       │       │                       │
                       │  ┌────▼─────┐                │
                       │  │ Per-host │  one logical   │
                       │  │ queues   │  queue / host  │
                       │  └────┬─────┘                │
                       │       │ next available host  │
                       └───────┼──────────────────────┘
                               │
                ┌──────────────┼──────────────────────┐
                ▼              ▼                       ▼
         ┌───────────┐  ┌───────────┐         ┌──────────────┐
         │ Fetcher 1 │  │ Fetcher 2 │  ...    │ Fetcher N    │
         │ (HTTP)    │  │ (HTTP)    │         │ (or headless)│
         │ + politeness                       └──────────────┘
         └─────┬─────┘
               │ HTML
               ▼
         ┌───────────────┐
         │ Content store │ → S3 / HBase
         └───────┬───────┘
                 │ event
                 ▼
         ┌───────────────┐
         │ Kafka: pages  │
         │ (fetched URLs)│
         └─┬─────┬───────┘
           │     │
           ▼     ▼
   Parser worker  Index pipeline (downstream)
   (extracts links)
           │
           ▼
   ┌────────────────────┐    ┌──────────────────┐
   │ URL dedup (Bloom)  │ ─▶ │ Back to Frontier │
   │ + URL state DB     │    │ (new URLs)       │
   └────────────────────┘    └──────────────────┘
</pre>

**Reading the diagram.** The cycle, distributed:

- **URL Frontier**: a service holding two levels of queues — by
  **priority** (high/med/low) and within each, **per-host** to
  enforce politeness.
- **Fetcher fleet**: pulls URLs from the Frontier; respects
  per-host cooldown; fetches via HTTP (or headless browser for
  JS sites).
- **Content store**: raw HTML goes to S3 / HBase.
- **Kafka stream**: a "page fetched" event is emitted.
- **Parser worker**: consumes the event, extracts links, checks
  dedup, sends new URLs back to the Frontier.

The cycle never stops. The Frontier is the heart; everything
revolves around it.

### 12.2 Internal API contract

The Frontier exposes:

```text
POST /v1/frontier/seed
  body: { urls: [...] }
  → 202

GET /v1/frontier/next                    (called by fetchers)
  → { url, host, priority }
  or 204 (queue empty)

POST /v1/frontier/done                   (after fetch)
  body: { url, success: bool }
  → 204

POST /v1/frontier/add                    (parser sends new URLs)
  body: { urls: [...], parentUrl }
  → 202
```

### 12.3 Data model

```text
url_state                                (the heart)
  url_hash       PK (SHA-1 of canonical URL)
  url            text
  host           text
  status         (NEW, FETCHING, FETCHED, FAILED)
  attempts       int
  last_fetched   timestamp
  next_due_at    timestamp                ← for re-crawl scheduling
  priority       int                       ← 1=high, 5=low
  content_hash   bytes                     ← for change detection

robots_cache
  host PK, robots_txt, fetched_at

per_host_queue                            (in Redis)
  key: hostq:{host}
  type: ZSET (sorted by priority + next_due_at)

global_priority_queue                     (in Redis)
  key: priq:{priority_level}
  type: LIST of hostnames with work to do

content_store
  url_hash, fetched_at, content_blob (in S3), headers
```

## Chapter 13 — Step 3: Deep dive — the URL Frontier

The most interesting piece. Let's design it carefully.

### 13.1 Two-level queue structure

```text
┌────────────────────────────────────────────┐
│ Priority queues (5 levels: P1 ... P5)      │
│                                              │
│  P1: [hostA, hostB, hostC, ...]             │  high priority
│  P2: [hostD, hostE, ...]                    │
│  P3: [hostF, hostG, ...]                    │
│  P4: [hostH, ...]                            │
│  P5: [hostI, ...]                            │  low priority
└────────────┬────────────────────────────────┘
             │ pick highest-priority host with available time
             ▼
┌────────────────────────────────────────────┐
│ Per-host queues                              │
│                                              │
│  hostA: [url1, url2, url3, ...]             │
│  hostB: [urlA, urlB, ...]                   │
│  ...                                         │
└──────────────────────────────────────────────┘
```

**The flow**: a fetcher asks for the next URL. The Frontier:
1. Picks the highest-priority queue with at least one host
   ready to fetch (cooldown passed).
2. Pops a host from that queue.
3. Pops a URL from that host's per-host queue.
4. Updates the host's "next allowed fetch time."
5. Returns the URL.

This gives us **priority** at the global level AND **politeness**
at the host level — without one starving the other.

### 13.2 Politeness enforcement

```text
each host has a `last_fetched_at` timestamp.

next_allowed_at(host) = last_fetched_at(host) + max(
   1 second (default),
   crawl_delay from robots.txt
)
```

A host with `Crawl-delay: 5` waits 5 seconds between fetches.
Without one in robots, default to 1 second.

A misbehaving crawler **gets IP-banned across thousands of sites**.
Politeness is not optional.

### 13.3 Avoiding starvation

A host with a million URLs to crawl would dominate priority P1
forever, starving P2-P5. We mitigate:

**Per-host budget per cycle**: each host gets at most N URLs from
each priority level per minute. Excess re-queued to the next
priority level down.

**Inter-priority rotation**: even at P1, after handling K URLs in
a row, the fetcher rotates to P2 for one URL.

These ensure fairness across hosts AND priorities.

## Chapter 14 — Step 3: Deep dive — URL dedup

### 14.1 The Bloom filter approach

```text
total seen URLs over years    = 100B
per-URL canonical form         = ~80 chars
storage if exact set           = 8 TB
Bloom filter (10 bits/URL, 1% FPR):
   100B × 10 bits / 8 = 125 GB total
   shard across 10 nodes = 12.5 GB each
```

**Bloom is the only way.** The 1% false-positive rate means we
occasionally skip a URL we should have crawled — acceptable.

### 14.2 Distributed Bloom

```text
shard by hash(url.host) → which Bloom shard owns this URL.

check operation:
   shard = hash(url.host) % numShards
   reply = shard.maybeContains(url)
```

Each Bloom shard handles its hosts' URLs.

### 14.3 The exact set (for HLD)

Even in HLD, sometimes we want exact dedup (high-value pages).
The `url_state` table is the truth — Bloom is the cheap fast path,
table is the safety net.

### 14.4 Canonical form

Before hashing for dedup, normalize:
- Lowercase the host.
- Sort query parameters.
- Strip tracking parameters (`utm_*`, `fbclid`, etc.).
- Resolve relative paths (`/a/./b` → `/a/b`).
- Strip fragments (`#section`).

Two URLs that look different but mean the same thing should hash
the same.

## Chapter 15 — Step 3: Deep dive — re-crawl scheduling

### 15.1 The score function

```text
score(url) = importance(url) × volatility(url)

importance = inbound_link_count × log(authority_of_linkers)
volatility = (changes_per_crawl) / (crawls)

next_due_at = last_fetched + 1 / score
```

High-score URLs (news front pages) re-crawl every few minutes.
Low-score URLs (a static PDF) re-crawl monthly.

### 15.2 The scheduling loop

A background job runs daily:
- For each URL in `url_state`, compute new `next_due_at`.
- Add URLs whose `next_due_at` has passed back to the Frontier.

### 15.3 Detecting actual changes

Re-fetching only matters if the content changed. Optimization:
**conditional GET**:

```text
GET /page HTTP/1.1
If-Modified-Since: Tue, 01 Jan 2026 00:00:00 GMT

Server may respond:
   304 Not Modified  → don't bother parsing; skip
   200 OK            → new content; process
```

Saves ~30% of re-crawl bandwidth in practice. Sites that don't
support `If-Modified-Since` we fall back to **content-hash
comparison** (compare with stored hash; skip if same).

## Chapter 16 — Step 3: Deep dive — JavaScript-heavy sites

### 16.1 The two tiers

Most pages are HTML — fetch via plain HTTP, parse with a library.
**Some pages require JavaScript execution** — React apps where the
"useful" HTML is generated client-side.

```text
HTTP fetcher tier:
   fast (~50 ms per page)
   handles ~80% of URLs

Headless browser tier (Puppeteer / Playwright):
   slow (~2-10 sec per page; full browser instance)
   handles the remaining ~20% (selected by need)
```

### 16.2 The detection heuristic

```text
1. Fetcher pulls URL, tries plain HTTP.
2. Parser looks at the result:
     - If it has substantial content + links → done.
     - If it's mostly empty + a "loading" placeholder → route to
       headless tier.
3. Cache the decision: "this host needs headless" → skip the
   plain HTTP step next time.
```

### 16.3 Cost trade-off

Headless browsers are **10-100× slower** and **far more
expensive**. Reserve for high-value pages.

## Chapter 17 — Step 3: Deep dive — content storage

```text
each fetched page → object store (S3) with a URL-derived key.

S3 layout:
   crawl/{date}/{host}/{url_hash}.gz

metadata in url_state table (or HBase):
   url_hash, last_fetched, content_hash, status, ...
```

**Append-only.** Old fetches kept (we may want to compare with
earlier versions). Lifecycle policy moves cold data to S3 Glacier
after N months.

## Chapter 18 — Step 4: Wrap up

### 18.1 At 10× scale

10× = 200K fetches/sec. More Bloom shards, more Frontier nodes,
more Fetcher workers. Same architecture; more boxes.

### 18.2 At 100× scale

100× pushes against the operational limit of a single crawl
center. Multi-region crawlers fetch from regions close to the
target hosts (faster + politer); content replicated globally.

### 18.3 Failure modes

| Failure | Mitigation |
|---|---|
| Fetcher fails | Mark FAILED; retry with back-off; skip after N attempts |
| Frontier shard down | Other shards continue; in-flight URLs lost (re-queued on recovery) |
| Bloom filter inconsistency | Periodic rebuild from url_state |
| Misbehaving site (returns garbage) | Skip + alert; possibly blocklist |
| Crawler trap (infinite URLs) | Detect via depth limit + pattern matching; blocklist |
| robots.txt fetch fails | Default-deny + retry hourly |

### 18.4 What's out of scope

- **Search indexing** (separate system).
- **PageRank** (separate batch job).
- **De-duplication of content** across URLs (separate problem).

### 18.5 Trade-off summary

| Choice | Take | Pay |
|---|---|---|
| Two-level Frontier | Priority + politeness | Complex data structure |
| Bloom filter dedup | Tiny memory; cheap | 1% false-positive rate |
| Per-host queues | Real politeness | More queues to operate |
| HTTP + headless tiers | Fast common case; correct for SPAs | Cost of headless infra |
| Conditional GET | Saves bandwidth | Slight complexity |
| Append-only content store | Versioned history | Storage grows |
| Multi-region (at scale) | Fast fetches; polite to local sites | Replication cost |
