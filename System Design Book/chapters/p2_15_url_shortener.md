# URL Shortener

A URL shortener takes a long URL like
`https://example.com/articles/2026/05/very-long-slug?ref=newsletter` and gives
you back a short alias like `https://sh.rt/aB3xQ` that redirects to it. Two
APIs, a tiny data model, and an enormous amount of design hidden inside the
"100:1 reads-to-writes" line. This is the canonical opening question for HLD
interviews, and a perfect first scale-out from the repo's in-process service.

## Step 1 — Scope and back-of-envelope

### Functional requirements

- **Shorten:** given a long URL, return a short code (and the full short URL).
- **Resolve:** given a short code, redirect to the long URL.
- **Custom aliases:** users can choose their own code (`/my-talk`).
- **Expiration / deactivation:** codes can have a TTL.
- **Basic analytics:** click count per code.

### Non-functional requirements

- **Reads dominate.** Read:write ratio ≈ 100:1.
- **Low latency on resolve** — sub-50ms p99 globally.
- **High availability** for resolve — short URLs in emails, ads, QR codes
  must keep working.
- **Storage durable** — long URLs must not be lost.

### Back-of-envelope

| Quantity | Estimate | Reasoning |
|---|---|---|
| Writes per day | **100 M** | A meaningful product scale. |
| Average write QPS | **~1,160** | 100M / 86,400. |
| Peak write QPS (×3) | **~3,500** | Daily peaks. |
| Reads per day | **10 B** | 100:1 ratio. |
| Average read QPS | **~116K** | 10B / 86,400. |
| Peak read QPS (×3) | **~350K** | Cacheable! |
| Bytes per record | **~100 B** | code + URL + timestamps + owner. |
| Storage per year | **~3.6 TB** | 100M × 365 × 100B. |
| Short codes for 10 years | **~365B records** | drives ID length. |

### What the numbers tell us

- **Read-heavy** → cache aggressively. With even 90% hit rate, the DB serves
  ~35K req/s peak — manageable on a single primary with read replicas.
- **Writes are easy** at 3.5K/sec.
- **Storage is moderate** — 36 TB over 10 years. One sharded SQL or KV cluster.
- **365B IDs in 10 years** → ~38.5 bits → **7-character base62** ID
  (62⁷ ≈ 3.5 trillion) is plenty.

The shape of the design is decided by these three lines.

## Step 2 — High-level design

<pre class="diagram">
            ┌──────────┐
   client ─▶│  CDN     │ ─── cache hit for popular short URLs ──┐
            └────┬─────┘                                         │
                 │                                               │
            ┌────▼─────┐    ┌────────────┐    ┌──────────────┐  │
            │  LB      │ ──▶│  API tier  │ ──▶│ Cache (Redis)│──┘
            └──────────┘    └────┬───────┘    └────┬─────────┘
                                 │                  │ miss
                            shorten path            ▼
                                 │           ┌──────────────┐
                                 │           │  Database    │
                                 │           │ (sharded)    │
                                 ▼           └──────────────┘
                          ┌──────────────┐
                          │ ID Generator │ (Snowflake / Base62)
                          └──────────────┘
</pre>

### API contract

```text
POST /urls
  body: { longUrl, customAlias?, ttlSeconds? }
  201:   { shortCode, shortUrl, expiresAt }
  409:   alias already taken

GET /{shortCode}
  302:   Location: <longUrl>
  404:   not found / expired
```

`POST /urls` should be **idempotent** when the caller supplies an
`Idempotency-Key` header — retries return the same `shortCode`.

### Data model

```text
urls
  short_code     PK  CHAR(7)       (base62, indexed)
  long_url           TEXT
  owner_id          BIGINT NULL
  created_at        TIMESTAMP
  expires_at        TIMESTAMP NULL
  alias             VARCHAR(20) UNIQUE NULL
```

That's it. Avoid the temptation to put click counts on this row — that's a hot
update path. Put clicks in a separate, append-mostly table or stream.

```text
url_clicks  (partitioned by day)
  short_code, ts, ip_hash, ua_hash, ref_hash
```

## Step 3 — Deep dive

### 3a — Generating short codes

Three approaches, ranked:

**Pre-generated pool of unique IDs (the "key generation service").**

A background service generates batches of unique 7-char base62 strings into a
"available" queue. Each API server pulls a batch (say 1,000) at a time and
hands them out one by one. Collisions are impossible: each ID was minted by a
process that owns its range.

<pre class="diagram">
   ┌─────────────┐   pulls a batch    ┌────────────┐    serves    ┌─────────┐
   │ Key Gen Svc │ ─────────────────▶ │ App server │ ───────────▶ │ client  │
   │ (pool of IDs│                    │ (local 1K) │              └─────────┘
   │  in Redis/Z)│
   └─────────────┘
</pre>

Trade-off: a server crash loses its current batch (small leak; harmless at 7
chars).

**Snowflake-style IDs, base62-encoded.**

A 64-bit Snowflake (41 ts + 10 machine + 12 seq) is ~10–11 base62 digits — too
long for our 7-char goal, but you can shorten by:

- using a shorter timestamp (since launch),
- folding the machine id into the bucket choice,
- keeping the per-ms sequence as the variable suffix.

Trade-off: complexity for the sake of avoiding the key-gen service.

**Hash of the long URL.**

Compute `hash(longUrl)` → take 7 base62 chars. Same long URL always maps to the
same short code (cute property). **Collisions are real** — birthday paradox at
62⁷ is non-trivial at our scale, so you still need a collision-resolution path
(rehash with a salt, or fall back to a pool ID).

> **Default answer in an interview: the pool / key-gen service.** It avoids
> collisions, is trivially fast, and explains cleanly.

### 3b — The 100:1 read pile: caching strategy

This is the line you'll hear "design TinyURL" on every time. **Cache-aside on
Redis, keyed by `shortCode`, with a few smart tweaks:**

1. **Hot-key surge guard.** Popular shorts (one viral link → millions/sec) can
   melt a single Redis shard. Replicate the hottest keys to N shards (the
   "fan-out" trick) and pick at random per request.

2. **Negative caching.** A nonexistent short code (someone scanning for
   `aaaaaaa..zzzzzzz`) becomes a DB hit every time. Cache the 404 for a short
   TTL with a "tombstone" marker.

3. **CDN edge caching.** A short URL is just a redirect — perfect for the CDN.
   Set `Cache-Control: public, max-age=300, stale-while-revalidate=60`. Most
   requests never reach your origin.

4. **Bloom filter at the app tier.** Bloom of "definitely-exists" codes. Lets
   you reject obviously-bad inputs without hitting Redis.

With these in place, the database sees only **first-time misses** and writes —
which is exactly what we sized it for.

### 3c — Sharding the database

365B records / 10 years / 7-char codes — one MySQL doesn't fit (rows yes, but
random-access read load and write throughput will not).

| Sharding key | Why it works | Why it doesn't |
|---|---|---|
| **By short_code prefix** (e.g. first char of code) | Reads route locally; no scatter-gather | Hotspots: popular prefixes get hot |
| **By hash of short_code** | Even distribution | Range queries across codes impossible (we don't need them) |
| **By owner_id** | Locality per user | Anonymous shortens have no owner; load skew on big customers |

The standard pick: **hash by `short_code`**. Resolve always knows the code, so
the route is direct. Apply consistent hashing so you can grow the cluster
without re-mapping most of the keyspace.

### 3d — Idempotency

When `POST /urls` is retried (network hiccup), we must not allocate a new
short code. Two layers:

1. **Idempotency-Key header.** The server stores `(key → short_code)` for 24h.
   A retry returns the same code.
2. **Custom alias collision.** Already taken? 409. The client decides what to do.

### 3e — Expiration and cleanup

Two simple options:

- **Lazy expiry.** Check `expires_at` on read; return 404 if past. A background
  job sweeps and deletes once a day.
- **TTL in the cache, soft delete in the DB.** Cache entries expire on their
  own; DB rows stay until the sweeper.

Lazy expiry is enough at this scale; physical deletion is a separate, throttled
job to keep the table small.

### 3f — Analytics path (write path, separated)

Click counts on the URL row would be a hot write. Better:

<pre class="diagram">
   GET /code ─▶ resolve ──┬──▶ 302 redirect
                          │
                          └──▶ fire-and-forget event to Kafka
                                       │
                                       ▼
                                 ┌────────────┐
                                 │ Aggregator │ → click counts (per code, per day)
                                 └────────────┘
</pre>

The redirect is on the critical path; the click event is async. Even if the
event is lost (rare), the user's redirect still happens.

## Step 4 — Wrap up

### Bottleneck at 10× scale

10× reads → ~3.5M peak QPS. CDN absorbs most; Redis cluster handles the rest.
The challenge becomes **operational**: cache warming after a Redis failover,
key-gen pool exhaustion under sudden traffic spikes (mitigation: pool runs
auto-refill watermark).

### Failure modes

| Failure | Mitigation |
|---|---|
| Redis cluster outage | Fall back to DB; circuit-break to protect it; serve from CDN cache for popular codes |
| Sharded DB primary down | Read-only mode (resolves still work from cache and replicas); shorten endpoint returns 503 |
| Key-gen service down | Each app server's local batch keeps shorten working for minutes |
| Malicious shortener of malicious URLs | Run a URL scanner on shorten path; maintain a Bloom of bad domains |

### What's out of scope (and why)

- **Custom domains.** Adds a per-tenant routing layer; not the core problem.
- **OAuth / multi-tenant ACL.** Separate identity service.
- **Geographic data residency.** Region-pinning a short code complicates the
  hash. Possible, but a stretch goal.

### Trade-off summary

| Choice | Take | Pay |
|---|---|---|
| Pool-based ID generation | No collisions, fast, simple | Operational dependency on key-gen pool |
| Cache-aside + CDN | Read scale almost for free | Cache invalidation on URL update is the price |
| Hash-shard on short_code | Even distribution | No code-range queries (we don't need any) |
| Click events to Kafka | Resolve stays sub-ms | One more system to operate |

<div class="revision" markdown="1">

**Revision card — URL Shortener**

- **Numbers to know:** 100:1 read:write ratio; **7-char base62** gives 62⁷ ≈
  3.5T codes.
- **Default ID strategy:** **pre-generated pool** of unique base62 codes from
  a key-gen service. No collisions.
- **Read path:** CDN → Redis (cache-aside) → DB. Negative cache for 404s.
- **Write path:** idempotency key; create-or-fetch by alias.
- **Sharding:** hash by `short_code`; consistent hashing.
- **Analytics on a side path** (Kafka → aggregator). Never on the critical
  redirect.

</div>
