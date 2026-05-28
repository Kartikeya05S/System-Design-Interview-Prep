# Web Crawler

Build the part of Google that fetches the web. Or the part of an
e-commerce price tracker that watches competitor pages. A crawler is the
canonical **producer-consumer at planetary scale**, with a half-dozen
careful design choices (politeness, dedup, freshness) that interviewers
love because there's no single right answer — only sensible trade-offs.

## Step 1 — Scope and back-of-envelope

### Functional requirements

- Given a **seed list** of URLs, fetch them and **discover** new URLs from
  their content (HTML links).
- **Don't re-crawl** the same URL too often.
- **Respect** the site (robots.txt, per-host rate limit).
- **Store** fetched pages (or pass them downstream for indexing).
- **Continuous** operation — recrawl pages as they change.

### Non-functional

- **Massive horizontal scale** — billions of URLs, hundreds of millions
  of hosts.
- **Polite** — never crash a site by accident.
- **Resumable** — a node crash must not lose URLs or re-do work.
- **Selective** — prioritize important pages over the long tail.

### Back-of-envelope

| Quantity | Estimate |
|---|---|
| Pages to crawl (initial) | 10B |
| Avg page size | 500 KB |
| Total raw storage | **5 PB** |
| Pages per re-crawl cycle (monthly) | 10B → ~3,800 /sec average |
| Fetcher peak QPS | ~20K /sec across all crawl workers |
| Distinct hosts | ~500M |

The dominant constraints are **storage** and **politeness** — a single
node hammering one host is unacceptable.

## Step 2 — High-level design

<pre class="diagram">
   ┌─────────────┐    ┌───────────────────────┐    ┌──────────────┐
   │ Seed list / │───▶│ URL Frontier           │◀──┤ URL extractor│
   │ recrawler   │    │ (priority queue;      │    │ (from HTML)  │
   └─────────────┘    │  per-host scheduling) │    └──────┬───────┘
                       └─────────┬─────────────┘           │
                                  │                         │
                                  ▼                         │
                       ┌──────────────────────┐             │
                       │ Fetcher workers      │             │
                       │ (HTTP, robots,       │             │
                       │  per-host budget)    │             │
                       └─────────┬────────────┘             │
                                  │                         │
                                  ▼                         │
                       ┌──────────────────────┐             │
                       │ Content store        │             │
                       │  (S3 + metadata DB)  │             │
                       └─────────┬────────────┘             │
                                  │ parsed HTML             │
                                  ▼                         │
                       ┌──────────────────────┐             │
                       │ Parser / extractor   │ ────────────┘
                       └──────────────────────┘
                                  │
                                  ▼
                          (downstream: index,
                           rank, signal pipeline)
</pre>

### Data model

```text
url_state                          (the soul of the system)
  url_hash       PK (SHA-1 of canonical URL)
  url            text
  host           text
  last_fetched   timestamp NULL
  next_due       timestamp
  status         (NEW, FETCHING, FETCHED, FAILED)
  attempts       int
  content_hash   bytes NULL        (for change detection)
  priority       int

robots_cache                       (per host)
  host PK, robots_txt, fetched_at

content
  url_hash, fetched_at, content_blob (in S3), headers
```

## Step 3 — Deep dive

### 3a — The URL Frontier (the heart of the system)

The Frontier is **not just a queue**. It has three jobs:

1. Decide **which URL to fetch next** (priority by importance / freshness).
2. **Spread fetches across hosts** so no single host gets hammered.
3. Be **resumable** — a crashed worker re-issuing the same URL is fine.

Standard design (Mercator / Google-style):

<pre class="diagram">
     incoming URLs (from extractor, seed, recrawler)
                       │
                       ▼
            ┌──────────────────────┐
            │ Priority queues      │  one per priority level (1=hot, ...,
            │  (Kafka topics or    │   N=long-tail)
            │   Redis sorted sets) │
            └──────────┬───────────┘
                       │ a worker picks from highest non-empty level
                       ▼
            ┌──────────────────────┐
            │ Per-host queues      │  one logical queue per host
            │ (sorted by next-fetch│  → ensures one host at a time
            │  time)               │
            └──────────┬───────────┘
                       │
                       ▼
                  fetcher worker
</pre>

A fetcher worker pulls **(host, url)** from a per-host queue, fetches,
then enforces a **per-host cooldown** (e.g., 1 fetch per host per
second). The two-level design is what keeps a popular site (10M URLs)
from saturating the crawler while starving everyone else.

### 3b — Dedup — Bloom filter over URLs

Naively storing a Set of all crawled URLs is 10B entries — even hashed,
that's hundreds of GB. Use a **Bloom filter** to answer "have I seen
this URL before?":

- ~10 bits per URL for 1% false-positive rate → 10B × 10 bits = **12.5 GB**
  in memory.
- A false positive means we skip a URL we've never crawled — acceptable,
  rare.
- A false negative is impossible — we never re-crawl unnecessarily on
  the dedup path (we may still re-crawl by *policy*).

For exact dedup (when the FP rate matters), the URL state table is the
truth; the Bloom filter is the cheap fast-path.

### 3c — robots.txt and politeness

Every host has a `robots.txt` describing what's crawlable. The fetcher:

1. Checks `robots_cache` for the host's policy (TTL ~ 1 day).
2. On miss, fetches `/robots.txt`, parses, caches.
3. Honors `Disallow`, `Crawl-delay`, `User-agent` directives.

Politeness goes beyond robots.txt:

- **Per-host concurrent fetches = 1** (default). Configurable per host.
- **Per-host rate = 1 req/sec** (default). Honor higher rates when site
  declares.
- **Random jitter** to avoid synchronized fleet-wide spikes.

A misbehaving crawler gets IP-banned across thousands of sites. Bad
politeness is an outage.

### 3d — Change detection — content hashing

Re-crawling a page that hasn't changed wastes everything. Two
optimizations:

- **HTTP conditional GET** (`If-Modified-Since`, `If-None-Match`). The
  server returns `304 Not Modified` if nothing changed — no body
  transferred. Cheap.
- **Content hashing** on body. Store a hash; on re-fetch, compare. If
  unchanged, skip re-parsing and re-indexing.

These two together cut downstream costs dramatically. About 30–40% of
re-crawls hit a 304 or matching hash.

### 3e — Re-crawl scheduling

Not all pages deserve the same attention. A typical scheduler scores each
URL on:

- **Importance** — incoming link count, host rank, click-stream.
- **Volatility** — how often this URL has changed in past crawls.
- **Last fetched** — older means more due.

Result: `next_due_at` per URL. The Frontier reads URLs in `next_due_at`
order. Hot URLs (news sites' homepages) cycle every few minutes; static
documents cycle monthly.

### 3f — Crawler traps

A site can serve infinite URLs: `/page?p=1`, `/page?p=2`, ...
forever. Defenses:

- **Per-host URL budget** — a cap on URLs fetched per host per day.
- **Pattern detection** — if URLs follow a parameter pattern with
  identical content, deduplicate by canonical URL.
- **Max depth** — don't follow links deeper than N hops from any seed.
- **URL canonicalization** before dedup: strip session IDs, sort query
  params, lowercase host, etc.

### 3g — Storage of fetched content

Raw HTML goes to **object storage** (S3); metadata (status, headers,
hashes) goes to the URL state DB. The parser is a downstream consumer:

```text
fetch event → S3 (raw HTML)
            → Kafka topic `fetched-pages` (event with S3 URI + metadata)
            → parser consumer extracts text + links
            → links go back into the Frontier (after dedup)
            → text goes to the index pipeline (Search Engine chapter)
```

This **decouples** crawling from parsing/indexing. The fetcher can run
flat-out without waiting on slow downstream work.

### 3h — Distributed coordination

The Frontier is sharded by **host hash** — all URLs for one host live on
one shard. Why:

- The per-host rate limit is enforced **locally** on the owning shard.
- A worker pulling from a shard never accidentally double-loads a host.

Hosts are rebalanced via consistent hashing when shards are added.

### 3i — JavaScript-heavy pages

Modern sites are SPAs — HTML is mostly empty until JS runs. The crawler
maintains **two fetchers**:

- **Lightweight HTTP fetch** for the long tail.
- **Headless browser fetch** (Chrome / Puppeteer) for pages where the
  HTTP fetch yields no useful content.

The headless fetcher is 10–100× slower; reserved for high-priority or
JS-dependent sites.

## Step 4 — Wrap up

### Bottleneck at 10× scale

10× crawl rate → ~40K fetches/sec, ~50 PB storage. The constraint
becomes **outbound bandwidth and IP-reputation management**, not compute.
Mitigations: many egress IP pools, geographic distribution of fetchers,
deals with major hosts for higher rate budgets.

### Failure modes

| Failure | Mitigation |
|---|---|
| Fetcher node crash | URL goes back to Frontier after a visibility timeout (same as a task queue) |
| Frontier shard down | URLs for those hosts pause; others unaffected |
| Site rate-limits us | Honor 429 + Retry-After; reduce per-host concurrency |
| Bad parse poisoning the index | Sandboxed parser; failures don't block the fetcher |
| Crawl trap | Per-host budget kicks in; alert |
| Robots-disallowed crawl | Policy violation; **immediate halt** for that host; on-call paged |

### What's out of scope

- **Building the search index itself** — see the Search Engine chapter.
- **Page rank / link analysis** — separate batch job over the link graph.
- **Specialized crawlers** (image, video, code) — same architecture,
  different parsers.

### Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Two-level Frontier (priority + per-host) | Polite and prioritized | More queues to operate |
| Bloom filter dedup | Tiny memory; cheap | Small false-positive rate |
| Conditional GET + content hashing | Big savings on re-crawl | Extra hashing CPU |
| Object store + Kafka decoupling | Fetcher decoupled from index | Two systems instead of one |
| Headless browser tier | Crawls JS-heavy sites | Much slower; reserve for high-value |

<div class="revision" markdown="1">

**Revision card — Web Crawler**

- The **URL Frontier** is the heart: priority queues feeding **per-host
  queues** with cooldowns. Sharded by **host hash**.
- **Bloom filter** for URL dedup (10 bits/URL, 1% FP, ~12 GB for 10B URLs).
- **robots.txt + per-host rate limit + random jitter** = politeness.
- **Conditional GET + content hash** to skip unchanged pages.
- **Object store (S3) for content** + **Kafka event** to decouple from
  parser/indexer.
- **Re-crawl schedule** = importance × volatility × age.
- **Headless browser** tier for JS-heavy sites; ordinary HTTP for the
  long tail.

</div>
