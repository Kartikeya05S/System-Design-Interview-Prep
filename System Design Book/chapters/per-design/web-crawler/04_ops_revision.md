# Part IV — Operations

## Chapter 19 — Failure modes in detail

### 19.1 Crawler trap

**Scenario.** A calendar site generates infinite URLs:
`/cal/jan/?prev=dec`, `/cal/dec/?prev=nov`, ad infinitum.

**Detection.** Per-host URL count spikes; depth metric per URL.

**Mitigation:**
1. **Max depth limit** (e.g., 50 hops from seed).
2. **Per-host URL budget per day** (e.g., 10K URLs max).
3. **Pattern detection** — if URLs match a repeating template,
   blocklist the pattern.
4. **Manual review** for top offenders.

### 19.2 Site banning the bot

**Scenario.** A site detects our crawler's IP range and bans us.

**Detection.** Per-host success rate drops to 0.

**Mitigation:**
1. **Confirm robots.txt compliance** (we should be).
2. **Review per-host rate** — were we polite enough?
3. **Contact site operator** (have a contact channel for major
   sites).
4. **Don't rotate IPs** to circumvent; that's bad-citizen behavior.

### 19.3 Storage near capacity

**Scenario.** Content store reaches 80% capacity.

**Mitigation:**
1. **Lifecycle policy** moves cold data to cheaper tier (Glacier).
2. **Compression**: re-compress with better algorithms (zstd over
   gzip).
3. **Deduplicate** content across URLs (same page at multiple
   URLs).
4. **Stop re-crawling** low-value pages.

### 19.4 Bloom filter false-positive rate too high

**Scenario.** Bloom filter is near full; FPR rises to 10%; we
start skipping URLs we haven't crawled.

**Detection.** "URL was new but Bloom said seen" rate metric.

**Mitigation:**
1. **Rebuild Bloom from url_state** with more bits.
2. **Or use a larger Bloom from the start.**

## Chapter 20 — Monitoring

### 20.1 Golden signals

| Signal | Threshold |
|---|---|
| Fetch rate | within historical norms |
| Per-host success rate | > 95% |
| Bloom false-positive rate | < 2% |
| Frontier queue depth | growing, not flat |
| Content store storage | < 70% |

### 20.2 Per-host metrics

| Metric | Why |
|---|---|
| Fetches per hour per host | Politeness verification |
| URL count per host | Detect traps |
| Average fetch latency per host | Identify slow hosts |
| Success rate per host | Identify problem hosts |

## Chapter 21 — Capacity planning

### 21.1 Scale drivers

| Component | Driver | When to scale |
|---|---|---|
| Fetcher fleet | URLs/sec target | Per-fetcher throughput |
| Frontier nodes | Hosts × URLs queued | Memory > 70% |
| Bloom shards | Total URLs in dedup | Memory > 70% per shard |
| Headless tier | JS-page fetch rate | Per-instance queue depth |
| Content store | Pages × content size | S3 cost |

### 21.2 Cost

At 20K fetches/sec, 5 PB content:

| Component | $/month |
|---|---|
| Fetcher fleet | ~$80K |
| Frontier service | ~$15K |
| Bloom + dedup | ~$10K |
| Headless browser tier | ~$50K |
| Content store (S3) | ~$110K |
| Bandwidth (outbound fetching) | ~$50K |
| **Total** | **~$315K/month** |

Per-page cost: **~$0.0005** including storage.

# Part V — Comparison and Revision

## Chapter 22 — How real systems are built

### 22.1 Googlebot

The reference at scale:
- **Crawls billions of pages monthly**.
- **Multi-tier indexing pipeline**.
- **Heavy headless rendering** for modern web.
- **Detailed publicly-documented bot behavior** (User-Agent,
  robots.txt strictness, fetch frequency).

### 22.2 Bingbot

- **Similar architecture** to Googlebot.
- **More aggressive about JS rendering** since 2017.

### 22.3 Common Crawl (open-source)

- **Petabyte-scale public crawl**.
- **Anyone can download** the corpus from S3.
- Uses **Apache Nutch** as its crawler.

### 22.4 What the patterns reveal

- **Two-level Frontier** is universal.
- **Bloom filter dedup** is universal at scale.
- **Politeness** is non-optional.
- **Headless browser tier** is universal for modern web.

## Chapter 23 — Interview cheat sheet

A 45-minute answer:

### Minutes 0–5: clarify
- "Crawl billions of pages; respect robots; polite; resumable."
- "Continuous; re-crawl based on importance × volatility."
- "Scale: 20K fetches/sec; 5 PB content."

### Minutes 5–10: back-of-envelope
- "100B URL dedup → Bloom filter only (10 bits/URL → 125 GB)."
- "Per-host politeness: 1 fetch/sec default."
- "5 PB content → S3 with lifecycle."

### Minutes 10–25: high-level design
- Draw: Frontier (priority + per-host) → Fetcher → Parser →
  dedup → back to Frontier.
- Two tiers: HTTP fetcher + headless browser.
- Content store (S3); url_state (HBase / sharded SQL).

### Minutes 25–40: deep dives
- **Two-level Frontier** (priority + per-host).
- **Bloom filter dedup**.
- **Politeness enforcement**.
- **Re-crawl scheduling** by importance × volatility.
- **Conditional GET / content-hash** for change detection.
- **Crawler trap mitigation**.

### Minutes 40–45: wrap up
- 10× scale → more shards.
- 100× scale → multi-region.
- Failures: trap → depth limit; site bans → contact operator;
  Bloom full → rebuild.
- Out of scope: indexing, PageRank.

### What earns "great" vs "good"
- **Naming Bloom filter dedup** with bit/URL math.
- **Two-level Frontier** explicitly.
- **Conditional GET / content-hash** for re-crawl efficiency.
- **Headless tier** for SPAs.
- **Crawler trap mitigation** before being asked.

## Chapter 24 — Revision card

<div class="revision" markdown="1">

**Revision card — Web Crawler**

**Three numbers**
- 20K fetches/sec cluster-wide; 5 PB content storage.
- 100B URL Bloom filter (10 bits/URL, 1% FPR) = 125 GB.
- Per-host politeness: 1 fetch/sec default (or `Crawl-delay`).

**LLD**
- 6 components: Frontier, Fetcher, Parser, Dedup, RobotsCache,
  Crawler.
- Main loop: pull → dedup → robots → fetch → save → parse →
  enqueue.
- **Producer-consumer** pattern.

**HLD architecture**
- **Two-level URL Frontier**: priority queues (5 levels) ×
  per-host queues (politeness).
- **Bloom filter dedup** (1% FPR, ~125 GB for 100B URLs);
  exact url_state DB as safety net.
- **Fetcher fleet**: HTTP tier + headless browser tier (for SPAs).
- **Content store**: S3 with lifecycle policy.
- **Kafka stream** for page-fetched events → parser, indexer.
- **Re-crawl scheduler**: importance × volatility → next_due_at.
- **Conditional GET / content-hash** to skip unchanged pages.
- **Robots.txt cache** with 24-hour TTL.

**Failure modes**
- Crawler trap → depth limit + pattern blocklist.
- Site bans → confirm robots compliance; contact operator.
- Bloom FPR high → rebuild with more bits.
- Storage near full → lifecycle policy; deduplicate.

**Trade-off summary**
1. Two-level Frontier → priority + politeness.
2. Bloom dedup → cheap at scale.
3. HTTP + headless tiers → fast common case; SPAs handled.
4. Conditional GET → re-crawl efficiency.
5. Per-host queues → real politeness.
6. Append-only content store → versioned history.

</div>

## Chapter 25 — Elevator pitch

> *"Distributed URL Frontier with two-level queues — priority
> across 5 levels, per-host within each — for prioritized,
> polite fetching. Bloom filter dedup (1% FPR; ~125 GB for
> 100B URLs) keeps memory tractable. Fetcher fleet pulls URLs,
> respects robots.txt, runs per-host cooldowns; falls back to
> headless browser tier for JS-heavy sites. Fetched content
> goes to S3; metadata to HBase. Re-crawl scheduler uses
> importance × volatility to set next_due_at; conditional GET
> avoids redundant downloads. The cycle never stops."*

Recite that — the design is covered.
