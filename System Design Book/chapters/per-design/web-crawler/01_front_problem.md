<div class="title-page">
<div class="title">Web Crawler</div>
<div class="subtitle">A Complete System Design — LLD to Production HLD (Googlebot)</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

A web crawler — Googlebot, Bingbot, the part of your e-commerce
price tracker that monitors competitors — is the canonical
**producer-consumer at planetary scale**. It must fetch billions
of pages, follow links to discover new ones, **be polite** (don't
take down sites by accident), **avoid traps** (infinite URL
spaces), and **keep up with the web changing** (re-crawl pages
when they update).

This book takes a web crawler from a single-process LLD (a queue +
a fetcher + an HTML parser) to the production architecture that
Google operates: a distributed URL frontier, Bloom-filter dedup,
politeness enforcement, and a re-crawl scheduler.

Two ladders:

- **The LLD ladder.** URL queue, fetcher with politeness delay,
  HTML parser extracting links, dedup set.
- **The HLD ladder.** Multi-level URL Frontier with priority +
  per-host queues; Bloom filter for URL dedup at scale;
  Kafka-based work distribution; HBase or similar for crawled
  content; re-crawl scheduler with importance × volatility scoring;
  headless-browser tier for JS-heavy sites.

Alex Xu's 4-step framework for the HLD half.

# Part I — The Problem

## Chapter 1 — What a web crawler actually does

The crawler's life:

```text
1. Start with a seed list of URLs.
2. Pick a URL from the queue.
3. Fetch it. Get HTML.
4. Parse HTML; extract links (the new URLs).
5. Dedup: have we seen this URL before?
6. If new: add to queue.
7. Store the content (for indexing later).
8. Repeat 2-7 forever.
9. Periodically re-fetch existing URLs to detect updates.
```

That's the cycle. The hard parts:

- **Scale**: billions of URLs; can't store them all in a Set in
  memory. Must use Bloom filters or external dedup.
- **Politeness**: don't fetch from the same host more than once
  per N seconds. The crawler should never look like a DDoS to a
  site's operators.
- **`robots.txt` compliance**: sites declare what's crawlable;
  honor it.
- **Traps**: a site with `/calendar/january/?prev=december` and
  links to `december/?prev=november` will recursively generate
  infinite URLs. Detect.
- **Re-crawl scheduling**: a news homepage changes every minute; a
  technical document changes every year. Don't waste effort.
- **JavaScript-heavy sites**: most modern sites need a browser
  to render. Run headless Chrome.

### Where a crawler lives

```text
   ┌────────────┐    ┌────────────────────────┐
   │ Seed list / │ ─▶ │ URL Frontier            │
   │ recrawler   │    │ (priority + per-host)   │
   └────────────┘    └─────────────┬──────────┘
                                    │
                                    ▼
                          ┌──────────────────┐
                          │ Fetcher workers   │  ← respects robots.txt
                          │ (per host budget) │  ← per-host cooldown
                          └─────────┬────────┘
                                    │ HTML
                                    ▼
                          ┌──────────────────┐
                          │ Parser            │  extracts links + text
                          └────┬─────────────┘
                                │
                ┌───────────────┼───────────────┐
                ▼                                ▼
       ┌──────────────────┐               ┌──────────────────┐
       │ URL dedup        │               │ Content store    │
       │ (Bloom + KV)     │               │ (S3 / HBase)     │
       └────────┬─────────┘               └──────────────────┘
                │ new URLs
                ▼
       (back to URL Frontier)
```

**Reading the diagram.** A cycle:

- **Frontier** is the heart — holds URLs to fetch, ranked and
  per-host queued.
- **Fetchers** pull URLs, respect politeness, fetch.
- **Parser** extracts links + text.
- **Dedup** filters new URLs from already-seen ones.
- **Content store** holds the fetched pages for downstream use
  (indexing, analysis).

The whole loop runs continuously; nothing stops.

## Chapter 2 — Clarifying requirements (Alex Xu, Step 1)

### Functional requirements

**Must-have**
- Given a seed list, **fetch and discover** URLs.
- **Dedup**: don't re-crawl the same URL too often.
- **Respect** robots.txt + per-host rate limits.
- **Store** fetched pages for indexing.
- **Continuous** operation — re-crawl old URLs as they update.

**Should-have**
- **Priority**: news homepages get crawled more often than static
  docs.
- **JavaScript rendering** for SPA sites.
- **Selective** crawling: focus on high-value pages.

**Out of scope**
- Building the search index (separate system).
- PageRank computation (separate batch job).

### Non-functional requirements

| Quality | Target |
|---|---|
| **Throughput** | 20K fetches/sec cluster-wide |
| **Polite** | < 1 req/sec per host (default) |
| **Resumable** | Crashes don't lose or re-do work |
| **Selective** | Prioritize valuable URLs |
| **Scale** | Billions of URLs; petabytes of stored content |

Two dominant qualities:

> *"This is a massive producer-consumer system with strict
> per-host politeness, Bloom-filter-based dedup, and a
> priority-ranked URL queue."*

Memorize: **producer-consumer, polite, Bloom-dedup,
prioritized**.

### Assumptions

1. **Seed list** is provided (top news sites, social platforms,
   common bookmarks).
2. **DNS is not the bottleneck** (we cache resolutions).
3. **Storage is cheap** (object storage like S3).
4. **The web doesn't change atomically** (sites publish at all
   times of day).

### Out of scope

| Excluded | Why |
|---|---|
| Search index | Different system (Search Engine book) |
| PageRank | Batch job over the link graph |
| Specialized crawlers | Same architecture, different parsers |
| Crawler authentication | Out of base design |

## Chapter 3 — Back-of-envelope estimation

### The first number: total URLs

```text
URLs to crawl (initial)   = 10,000,000,000  (10B)
average page size         = 500 KB
total raw content storage = 5 PB
```

**5 PB of content** if we store everything. Most goes to object
storage; only metadata in our DB.

### The second number: fetch rate

```text
recrawl cycle (monthly avg) = 30 days
pages per cycle              = 10B
average per second           ≈ 3,800/sec
peak                         → 20,000/sec (cluster-wide)
```

**~20K fetches/sec at peak** across the entire cluster.

### The third number: per-host limit

```text
average host fetch rate      ≤ 1/sec
distinct hosts crawled        ≈ 500M (a big internet)
max possible per-host fetches = 500M/sec (if all hosts at max)
```

We almost never reach the max because **most hosts are rare**.

### The fourth number: URL dedup memory

```text
known URLs (over years)   = 100B (with all paths)
Bloom filter: 10 bits/URL = 1 TB
distributed across 100 nodes = 10 GB each
```

**Bloom filter is the only feasible dedup at this scale.** A
real set is too large.

## Chapter 4 — One sentence

> *"We're building a web crawler: 20K fetches/sec cluster-wide;
> URL Frontier with priority + per-host queues for politeness;
> Bloom filter for cheap dedup of 100B URLs; robots.txt
> compliance and per-host cooldown; HBase / object store for
> content; importance × volatility scheduling for re-crawl; a
> headless-browser tier for JS-heavy sites."*
