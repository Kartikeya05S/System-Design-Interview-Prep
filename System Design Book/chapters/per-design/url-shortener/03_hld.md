# Part III — High-Level Design

Now we scale the LLD to a production system. The class diagram from
Part II becomes a service-and-storage diagram; the `URLShorteningService`
class becomes a stateless microservice that can run on hundreds of pods;
the `ConcurrentHashMap` becomes a Redis cluster fronting a sharded SQL
database. The bones survive; the limbs scale.

We follow **Alex Xu's four steps**.

## Chapter 14 — Step 1 revisited: scope check

We already did this in Part I — scope, requirements, back-of-envelope.
Let's recap the three numbers that drive everything below:

- **3,500 writes/sec peak** — comfortable on a single DB primary.
- **350,000 reads/sec peak** — needs CDN + Redis + sharded DB.
- **~7 TB/year storage** — sharded SQL handles a decade with room to
  grow.

And the two-quality summary: **read-heavy, eventually consistent on
analytics**. Repeat this in your head every time you make a design
choice.

## Chapter 15 — Step 2: propose the high-level design

A good Step 2 produces three artifacts in this order:

1. A **boxes-and-arrows architecture diagram** with the request flows.
2. A **full API contract** — every endpoint, every header.
3. A **data model / schema** — every table, every column, every index.

We'll do each one, then walk a request through the system end-to-end.

### 15.1 The architecture

<pre class="diagram">
                                                        WRITE PATH
                                                        ─────────
                                            ┌─────────────────────────┐
                                            │ POST /urls              │
                                            │ (shorten)               │
                                            └─────────────────────────┘
                                                       │
                                                       ▼
   ┌──────┐   ┌──────────────┐   ┌────────────────────────────────┐
   │ CDN  │──▶│ Load balancer│──▶│ Stateless shortener service     │
   │      │   │ (Envoy/NLB)  │   │ (Kubernetes pods, auto-scaled)  │
   └──────┘   └──────────────┘   └────────┬──────────────┬────────┘
       ▲                                    │              │
       │ pre-warmed                         │ pull batch   │ persist
       │ on popular reads                   │              │
       │                                    ▼              ▼
   ┌──────┐                         ┌──────────────┐  ┌─────────────────┐
   │ CDN  │                         │ Key-Gen      │  │ Sharded URL DB  │
   │ edge │                         │ Service (KGS)│  │ (Postgres /      │
   │ cache│                         │ + Redis pool │  │ DynamoDB-style) │
   └──┬───┘                         └──────────────┘  └─────────────────┘
      │                                                     │
      │                READ PATH                            │ async event
      │                ─────────                            │
      │                                                     ▼
      │                                              ┌─────────────────┐
      │   ┌──────┐   ┌──────────────┐   ┌────────────┴────────┐        │
      │   │GET   │──▶│Stateless     │──▶│ Redis cache         │        │
      └─▶ │/code │   │resolver svc   │   │ (cache-aside)       │        │
          └──────┘   └──────┬───────┘   └────────┬────────────┘        │
                            │                    │ miss                  │
                            │                    ▼                      │
                            │             ┌─────────────┐               │
                            │             │ URL DB      │ ◀─────────────┘
                            │             │ (read       │
                            │             │  replicas)  │
                            │             └─────────────┘
                            │
                            ▼ fire-and-forget
                       ┌─────────────────┐
                       │ Kafka           │
                       │ (click events)  │
                       └─────────┬───────┘
                                  ▼
                       ┌─────────────────┐
                       │ Click aggregator│
                       │ (Flink / batch) │
                       └─────────┬───────┘
                                  ▼
                       ┌─────────────────┐
                       │ Click counts DB │
                       └─────────────────┘
</pre>

This one diagram captures most of the system. Let's walk through both
paths in detail.

### 15.2 Walking the write path

A user calls `POST /urls` with `{ longUrl: "https://example.com/..." }`.

1. **CDN / DNS routing.** The user's DNS resolves to the nearest edge
   point of presence; the CDN forwards `POST` requests directly to
   origin (writes are not cached).
2. **Load balancer.** Envoy / NLB routes the request to one of the
   shortener-service pods (round-robin or least-connections).
3. **Shortener service.** A stateless pod handles the request:
   - Validates the URL syntax (the `URLValidator` from the LLD).
   - If `customAlias` provided, validates and stages it.
   - **Pulls a short code from its local batch.** If batch is empty,
     requests a new batch from the **Key-Gen Service (KGS)** (1,000
     codes per batch).
   - Constructs the `urls` row and **inserts** it into the shard
     determined by `hash(short_code)`.
   - **DB unique constraint on `short_code` and `alias`** guarantees
     no duplicates even across pods.
   - Returns `201 Created` with `{ shortCode, shortUrl, expiresAt }`.
4. **Latency budget.** Most of this is the DB insert (~5–10 ms) and
   the KGS pull (rare, ~5 ms when it happens). Pod compute is < 1 ms.
   p99 of 50 ms is easy.

### 15.3 Walking the read path

A user clicks `https://sh.rt/aB3xQ`.

1. **CDN cache check.** The CDN may have a fresh entry for
   `/aB3xQ`. The 302 redirect is small and cacheable. **If hit
   (~85–95% of reads, depending on link popularity)**, the browser
   sees the redirect in ~10 ms with no origin traffic.
2. **Origin fetch on miss.** CDN forwards to the load balancer →
   resolver service pod.
3. **Cache check.** The pod does a `GET aB3xQ` against Redis.
   - **Cache hit (~95% of misses-from-CDN):** Redis returns the
     entry; service returns 302. Total p99 < 25 ms.
   - **Cache miss:** the pod looks up the URL in the shard determined
     by `hash(short_code)`, populates Redis with a TTL, returns 302.
     Total p99 < 50 ms.
4. **Click event emission.** The pod fires a `click_event` to Kafka
   **after** returning the 302 (fire-and-forget; we don't await the
   send). The user has already moved on; the click event is
   processed asynchronously.

### 15.4 Why each component is there

| Component | Reason it exists |
|---|---|
| CDN | Absorbs the head of the read distribution (popular URLs); reduces origin load 10–100× |
| Load balancer | Spreads traffic across stateless pods; isolates failures |
| Shortener service | Pure compute, no state; horizontal scaling for free |
| KGS + Redis pool | Globally unique short codes; coordination-free at issue time |
| Redis cache | Sub-millisecond reads; absorbs the middle of the distribution |
| Sharded URL DB | The source of truth; sees only cache misses + writes |
| Kafka + aggregator | Decouples click counting from the critical read path |
| Click counts DB | Analytics queries don't touch the hot URL DB |

The cleanest sentence to defend the whole architecture in one
breath: **"three layers absorb the read load (CDN → Redis → DB
replicas) and one side path absorbs the analytics writes (Kafka →
aggregator)."**

## Chapter 16 — Step 2 (continued): the full API contract

A real interview answer doesn't say "I'd build a REST API." It writes
the endpoints — verbs, paths, payloads, headers, error codes — out
loud. Below is the full contract we'd ship.

### 16.1 Shorten

```http
POST /v1/urls
Content-Type: application/json
Idempotency-Key: <client-supplied opaque, optional>
Authorization: Bearer <token>   (if user-attributed)

{
  "longUrl": "https://example.com/article-slug?ref=foo",
  "customAlias": "my-talk",            (optional)
  "ttlSeconds": 86400                  (optional; null = never expires)
}

→ 201 Created
{
  "shortCode": "aB3xQ",
  "shortUrl": "https://sh.rt/aB3xQ",
  "expiresAt": "2026-05-29T10:30:00Z" | null,
  "createdAt": "2026-05-28T10:30:00Z"
}

→ 400 Bad Request          (malformed URL, malformed alias)
→ 409 Conflict             (alias already taken)
→ 422 Unprocessable Entity (URL on blocklist, if scanning is enabled)
→ 429 Too Many Requests    (rate limit hit)
```

**The `Idempotency-Key` header** is the production-grade move. The
server stores `(idempotencyKey → shortCode)` for 24h. A retry returns
the original `shortCode` instead of issuing a new one. This is the
difference between "a glitchy network creates duplicate URLs" and
"a glitchy network is harmless."

### 16.2 Resolve

```http
GET /{shortCode}

→ 302 Found
Location: https://example.com/article-slug?ref=foo
Cache-Control: public, max-age=300, stale-while-revalidate=60

→ 404 Not Found       (unknown, expired, or deactivated)
→ 410 Gone            (deliberately deactivated)
→ 503 Service Unavailable (degraded mode, rare)
```

**Why 302 and not 301.** A 301 (permanent redirect) is aggressively
cached by browsers; a user's browser may *never* re-fetch. That
denies us:

- the ability to change the destination (A/B tests, re-direct
  campaigns),
- the ability to count the click on every visit.

302 is the production default for shorteners; t.co and bit.ly both
use it.

**The `Cache-Control` header** lets the CDN cache the redirect with a
short TTL. `max-age=300` = 5 minutes; `stale-while-revalidate=60`
allows the CDN to serve stale for an extra minute while it
re-fetches. This is the key knob for read-path latency.

### 16.3 Resolve by alias

```http
GET /a/{alias}     (the /a/ prefix prevents alias-vs-code ambiguity)
```

Same response shape as `GET /{shortCode}`.

A real product often unifies these — visiting `/my-talk` could
resolve as either code or alias by trying both. **Don't do that.**
Keep them on separate paths; ambiguity is a debugging nightmare.

### 16.4 Stats

```http
GET /v1/urls/{shortCode}/stats
Authorization: Bearer <token>      (typically owner-only)

→ 200 OK
{
  "shortCode": "aB3xQ",
  "longUrl": "https://example.com/article-slug?ref=foo",
  "createdAt": "...",
  "expiresAt": "..." | null,
  "totalClicks": 12345,
  "uniqueClicks": 9876,
  "clicksByDay": [
    { "date": "2026-05-28", "clicks": 1234 },
    ...
  ]
}
```

This endpoint reads from the **click counts DB**, not the URL DB. The
URL DB doesn't have click counts — those live separately so the URL
table stays write-cold.

### 16.5 Deactivate

```http
POST /v1/urls/{shortCode}/deactivate
Authorization: Bearer <token>

→ 204 No Content
→ 403 Forbidden  (not owner)
→ 404 Not Found
```

After deactivation, the resolve path returns 410 Gone instead of 302.
**Deactivation is soft** — we never delete the row, we set a flag.
Hard deletion is a separate background job (chapter 21).

### 16.6 Idempotency in detail

Let's spell out exactly what idempotency means here:

- **Without an `Idempotency-Key`**, retrying `POST /urls` with the
  same body creates a *new* `shortCode` each time. Probably fine for
  most clients; documents like every reasonable shortener (and like
  Stripe's API, the canonical reference).
- **With an `Idempotency-Key`**, the server first checks
  `idempotency_keys` table (or cache) for that key. If present →
  return the previously-issued `shortCode` with 200 OK. If absent →
  process as a new request, store the mapping for 24 hours.

The 24-hour window matches Stripe's. Long enough for any reasonable
retry; short enough that the table stays small.

## Chapter 17 — Step 2 (continued): the data model

Three tables. Each has every column justified.

### 17.1 `urls` — the source of truth

```sql
CREATE TABLE urls (
    short_code      CHAR(7) PRIMARY KEY,
    long_url        TEXT NOT NULL,
    custom_alias    VARCHAR(30),
    owner_user_id   BIGINT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at      TIMESTAMPTZ,
    is_active       BOOLEAN NOT NULL DEFAULT true,

    CONSTRAINT alias_unique UNIQUE (custom_alias),
    CONSTRAINT alias_format CHECK (
        custom_alias IS NULL OR
        custom_alias ~ '^[a-zA-Z0-9-]{1,30}$'
    )
);

CREATE INDEX urls_alias        ON urls (custom_alias)
                                   WHERE custom_alias IS NOT NULL;
CREATE INDEX urls_owner_active ON urls (owner_user_id, is_active)
                                   WHERE owner_user_id IS NOT NULL;
CREATE INDEX urls_expires_at   ON urls (expires_at)
                                   WHERE expires_at IS NOT NULL;
```

**Column-by-column reasoning:**

- **`short_code CHAR(7) PRIMARY KEY`.** Seven base62 chars. Primary
  key by short_code because the dominant access pattern is
  "resolve by short code" and we want clustered storage there.
  `CHAR(7)` is fixed-length — faster than `VARCHAR(7)` for fixed
  data. Postgres's actual storage is similar either way; the
  semantic clarity matters.
- **`long_url TEXT NOT NULL`.** Varies from 30 to a few thousand
  chars. `TEXT` is uncapped; that's correct. We trust the caller
  to provide a sane URL (validation happens at the API layer).
- **`custom_alias VARCHAR(30)`.** Nullable; unique when set. Length
  cap matches the application-level cap (30 is generous; common
  shorteners use 20). The format check is at the DB level too —
  defense in depth.
- **`owner_user_id BIGINT`.** Nullable for anonymous shortens.
- **`created_at TIMESTAMPTZ DEFAULT now()`.** With timezone, always.
  Don't store naive timestamps in 2026.
- **`expires_at TIMESTAMPTZ`.** Nullable for "never expires".
- **`is_active BOOLEAN`.** Soft delete; supports `deactivate` and
  the reverse if we want it.

**Index-by-index reasoning:**

- **`urls_alias`.** The PK is `short_code`, but we also resolve by
  alias. Partial index (`WHERE custom_alias IS NOT NULL`) keeps
  the index small.
- **`urls_owner_active`.** Owner-centric queries: "show me my
  active URLs." Composite index orders correctly for `WHERE owner
  AND is_active`.
- **`urls_expires_at`.** Used by the cleanup job to find URLs to
  reap. Partial; ignores never-expiring rows.

### 17.2 `idempotency_keys` — keep retries safe

```sql
CREATE TABLE idempotency_keys (
    idempotency_key  TEXT PRIMARY KEY,
    short_code       CHAR(7) NOT NULL REFERENCES urls(short_code),
    created_at       TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idem_created_at ON idempotency_keys (created_at);
```

The trailing 24-hour window is enforced by a periodic cleanup job
that deletes `WHERE created_at < now() - interval '24h'`.

### 17.3 `click_events` — append-only, partitioned

The redirect path emits a `click_event` to Kafka. The aggregator
consumes those events and writes both raw records (sampled) and
aggregates.

```sql
CREATE TABLE click_events (
    event_id        BIGSERIAL PRIMARY KEY,
    short_code      CHAR(7) NOT NULL,
    clicked_at      TIMESTAMPTZ NOT NULL,
    user_agent_hash BIGINT,
    referrer_hash   BIGINT,
    country_code    CHAR(2),
    ip_hash         BIGINT
) PARTITION BY RANGE (clicked_at);

-- One partition per day; auto-managed by pg_partman.
CREATE TABLE click_events_y2026m05d28
    PARTITION OF click_events
    FOR VALUES FROM ('2026-05-28') TO ('2026-05-29');
```

Per-day partitions means dropping old partitions is O(1). We keep
raw events for 30 days; aggregates forever.

### 17.4 `url_click_counts` — the aggregate

```sql
CREATE TABLE url_click_counts (
    short_code   CHAR(7) PRIMARY KEY,
    total_clicks BIGINT NOT NULL DEFAULT 0,
    last_updated TIMESTAMPTZ NOT NULL DEFAULT now()
);
```

Read for the stats endpoint. Updated periodically by the aggregator.
**Eventually consistent** — counts can lag by seconds, which is fine.

### 17.5 Schema sanity checks

A few things a strong candidate calls out:

- **No `clicks` column on `urls`.** Crucial. Putting clicks on the
  URL row would make every redirect a write to the URL DB. We've
  said "reads dominate writes by 100×" — that would be 350K writes/s
  to the URL DB, which is absurd.
- **No PII on the URL row.** No IP, no user agent. Those live on
  `click_events` (hashed), keeping the URL row tiny and cacheable.
- **The PK is the natural key (`short_code`), not a synthetic
  one.** No `urls.id` BIGSERIAL. The short code is the identity.

## Chapter 18 — Step 3: Deep dive — ID generation at scale

We've named this the hard part of the write path. Now we design it
seriously.

### 18.1 The pool-based key-generation service

The architecture again, isolated:

<pre class="diagram">
   ┌──────────────────────┐
   │ KGS workers (3-5)    │
   │  generate base62      │   pushes
   │  codes (random or     │ ───────────▶  ┌────────────────────┐
   │  counter-derived)     │               │ Redis pool          │
   │  validate uniqueness  │               │ (sorted set of      │
   │  against DB           │               │  available codes)   │
   └──────────────────────┘               └────────┬───────────┘
                                                     │
                                                     │ batch pulls
                                                     ▼
                                          ┌────────────────────┐
                                          │ Shortener service  │
                                          │ pods (local batch  │
                                          │ of 1000 codes)     │
                                          └────────────────────┘
</pre>

**Reading the diagram, left to right.** Three populations talk to each
other:

1. **KGS workers (3–5 of them)** continuously mint candidate short
   codes. Each candidate is checked against a Bloom filter of
   already-issued codes; rare Bloom hits fall through to a DB check;
   confirmed-new codes are pushed onto the pool.
2. **The Redis pool** is the cluster's shared buffer of pre-issued,
   verified-unique codes. We use a sorted set so `ZPOPMIN` is an atomic
   take (no two pods can grab the same code).
3. **Shortener pods** pull *batches* of 1,000 codes at a time and
   serve from a local in-memory list. Most `POST /urls` calls hit zero
   network round trips for code allocation — the batch is already on
   the pod.

The three stages are decoupled: KGS can lag behind the pods for a
while (we have ~30 seconds of buffer), and pods can crash without
duplicating codes (worst case: the local batch is lost, ~1,000 unused
codes — negligible against 62⁷).

**KGS generation strategy.** A worker generates random 7-char base62
strings, then checks against a **Bloom filter** of previously-issued
codes (held in memory) plus the DB. Collisions are rare — at 100M
issued / 3.5T keyspace = 0.003% chance per random pull. The Bloom
filter takes most of the load:

```text
bloom filter: 10 bits per element, 1% false positive rate
              100M elements × 10 bits = 125 MB
```

A 125 MB Bloom filter on each KGS worker; trivial.

**On a Bloom hit (might be a collision)**, the worker checks the DB
to confirm; if confirmed, regenerate. If false positive, push to
pool.

**Pool size.** Target 100K codes in the pool. At 3,500 writes/sec
peak, that's ~30 seconds of buffer — comfortable.

**Watermark refill.** Each KGS worker watches the pool size; when it
drops below 80K, generate more codes. When above 120K, pause. This
is a standard producer-consumer with backpressure.

### 18.2 Batch pull semantics

A shortener pod's local batch is 1,000 codes. When the pod restarts
or crashes, those 1,000 codes are **lost** — they're never used.

**Is this a problem?** No. The keyspace is 3.5 trillion; losing
1,000 per pod restart, even at 1,000 pod restarts per day, is
1M codes — negligible.

**Could we recover them?** Yes — on graceful shutdown, the pod could
push its local batch back to the pool. We don't, because the
complexity isn't worth it. Lost codes are a tiny leak.

### 18.3 Race conditions in the KGS

| Race | Mitigation |
|---|---|
| Two KGS workers generating the same code | Bloom filter is shared via Redis; if both miss, the DB unique constraint catches it on insert |
| Pod and KGS racing on the same code | Impossible by construction — the pool is a sorted set, `ZPOPMIN` is atomic |
| KGS crash mid-batch | The unsuccessful insert leaves the code in the pool; next pull picks it up |

### 18.4 Why not Snowflake here?

A common follow-up: "why not Snowflake-style IDs?"

Snowflake IDs are 64 bits = 11 chars in base62. Too long for our
7-char target. We could:

- truncate (loses the uniqueness guarantee),
- use a shorter epoch (still > 7 chars),
- combine timestamp + small machine ID + counter → bespoke encoding.

It's possible. It's also more complex than the pool design. **The
pool wins on simplicity, and simplicity wins arguments.**

### 18.5 Why not hash-based?

Already discussed in Part II. Collisions at 62⁷ get real at hundreds
of millions of records. The pool avoids them by construction.

The one case where hash-based wins: if **idempotency by long-URL** is
a product feature (same URL → always same code), then hash is the
natural fit. For our product, we explicitly chose to allow multiple
codes for the same URL — so pool it is.

## Chapter 19 — Step 3: Deep dive — caching the read pile

This is the single biggest piece of the read path. We have **350K
req/s peak**; the cache must absorb ~95% of that or the DB melts.

### 19.1 Cache placement

Three layers, closer to the user is faster:

<pre class="diagram">
   user ─▶ ┌─────────┐    ~85%  ┌─────────┐    ~95%  ┌─────────┐    ~99%
           │   CDN   │ hit ────▶│  Redis  │ hit ────▶│  DB     │
           └─────────┘          └─────────┘          └─────────┘
                  miss                miss                miss
                   ▼                   ▼                   ▼
                  ~15%                 ~5%                 ~1%
                  to origin           to DB               (network/disk)
</pre>

**CDN absorbs the head.** A popular short URL (viral tweet, ad
campaign) gets the same response over and over. CDN with `max-age=300`
collapses millions of requests into one origin call every 5 minutes.

**Redis absorbs the middle.** Moderately popular URLs that the CDN
hasn't cached or that just expired from the CDN. Redis sub-millisecond
response.

**DB sees the tail.** First-time resolves, cold URLs, cache misses.
At ~1% of total reads, ~3,500 req/s — the DB is comfortable.

### 19.2 The cache key and value

```text
key:   urlcache:{shortCode}
value: { longUrl, expiresAt, isActive }    (JSON or msgpack)
ttl:   24h, refreshed on access
```

Refreshing TTL on access (`EXPIRE` after `GET`) is the classic
sliding-expiry pattern — popular URLs stay cached as long as they're
popular.

### 19.3 Cache-aside (the strategy we use)

The standard pattern:

```python
def resolve(short_code):
    cached = redis.get(f"urlcache:{short_code}")
    if cached is not None:
        if cached == NEGATIVE_TOMBSTONE:
            raise NotFound
        return parse(cached)

    row = db.read("SELECT ... FROM urls WHERE short_code = ?", short_code)
    if row is None:
        # negative cache: don't pound the DB on the same missing key
        redis.setex(f"urlcache:{short_code}", 60, NEGATIVE_TOMBSTONE)
        raise NotFound

    if not row.is_active or row.expired():
        redis.setex(f"urlcache:{short_code}", 60, NEGATIVE_TOMBSTONE)
        raise NotFound

    redis.setex(f"urlcache:{short_code}", 86400, serialize(row))
    return row
```

Five things worth saying out loud:

1. **Cache-aside means the cache is a hint, not the truth.** A cache
   miss is normal, not an error.
2. **Negative caching with a tombstone.** Without it, a scanner
   walking `/aaaaaa..zzzzzzz` causes one DB miss per scan attempt.
   With it, the cache absorbs the scan after the first miss.
3. **Negative cache TTL is shorter** (60 s vs 24 h). A genuinely
   new URL becomes resolvable within 60 s; we accept that delay.
4. **Cache invalidation on update.** On `deactivate`, the service
   writes `DELETE urlcache:{shortCode}` immediately after the DB
   update. The CDN's TTL still holds — that's why deactivation
   isn't truly instant.
5. **No write-through.** A `POST /urls` writes only to the DB; the
   first resolve populates the cache. We don't pre-warm because
   most URLs are never resolved (URLs in private chat messages,
   unposted drafts).

### 19.4 Thundering herd on cache miss

Famous problem: 10,000 clients all request a recently-expired hot
URL at the same instant. All 10,000 miss the cache; all 10,000 hit
the DB. The DB melts.

Two mitigations:

**Single-flight loader.** The shortener pod that misses the cache
takes a per-key lock (in Redis: `SET lockkey EX 5 NX`). If it acquires
the lock, it loads from the DB and populates the cache. Other pods
that fail to acquire wait briefly and re-read from the cache.

**Jittered TTL.** Instead of all popular URLs expiring at the same
instant, add ±10% jitter to the TTL. Spreads cache misses over time.

### 19.5 The hot-key problem

A genuinely viral URL — Taylor Swift posts a t.co link to her album —
serves 100K req/s for one short code. The Redis shard holding that
key burns CPU at 100% on a single core (Redis is single-threaded per
shard).

Mitigations:

**Client-side L1 cache.** Each shortener pod keeps a tiny in-process
LRU of the last few hundred URLs it resolved. Absorbs duplicate
reads within milliseconds.

**Key splitting.** Replicate the hot key across N physical keys:
`urlcache:aB3xQ:0`, `urlcache:aB3xQ:1`, …, `urlcache:aB3xQ:9`. The
shortener picks a random suffix on read. **Writes** (cache
invalidations) broadcast to all suffixes. Spreads load 10× across
shards.

**Request coalescing.** When 1,000 misses for the same key arrive at
the same pod within 5 ms, fire one DB load and fan the result out to
all 1,000 waiters. Reduces DB load 1,000×.

### 19.6 Memory sizing

We computed in Part I: ~50M warm URLs × 250 B = ~12.5 GB. Add 2× for
replication and headroom → ~25 GB total. A 6-node Redis cluster with
4 GB each fits with room.

### 19.7 What about Memcached?

Memcached is simpler, faster at raw GET/SET, no persistence. Redis
gives us Lua scripts, sorted sets (used by the KGS pool), keyspace
notifications, and rich data types.

For this design, **Redis is the right choice** because the KGS pool
needs sorted sets and the cache benefits from Lua-backed atomic
operations on multi-key updates. If we only needed string GETs,
Memcached would do.

## Chapter 20 — Step 3: Deep dive — sharding the database

At 7 TB/year and growing, a single DB primary can't hold a decade.
We shard.

### 20.1 Sharding key choice

Options:

| Sharding key | Why it works | Why it doesn't |
|---|---|---|
| `short_code` (hashed) | Even distribution; every resolve is single-shard | No range queries on codes (we don't need any) |
| `short_code[0]` (range / first char) | Routing is trivial; same alphabetical neighborhood lives together | Hot prefixes (a few common first chars dominate) |
| `owner_user_id` | Owner-centric queries are local | Anonymous shortens have no owner; load skew on power users |
| `created_at` (time-based) | Cold archival is easy | Latest writes all hit one shard (write hotspot) |

**The standard answer is `hash(short_code)`.** Each shard owns a
slice of the 3.5T keyspace; reads route directly to the right shard
with no scatter-gather; writes are evenly distributed because the
codes are uniformly random.

### 20.2 Consistent hashing

We use **consistent hashing** so adding/removing shards doesn't
re-map the whole keyspace. The standard picture:

<pre class="diagram">
                       0
                       │
                  ◌────┴────◌
                  │         │       Each shard is placed at
              shard A    shard B    multiple positions on the ring
                  │         │       (virtual nodes) for even
                  │   K1    │       distribution.
                  ◌    ◌    ◌
                  │         │       Adding a new shard steals only
              shard D       │       the keys between its position
                  │     K2  │       and its predecessor — about 1/N
                  ◌────┬────◌       of the keys.
                       │
                    shard C
</pre>

**Reading the diagram.** The circle is a 0..2³² ring (think of it as
the output range of a hash function). Two things live on it:

- **Servers** (`A`, `B`, `C`, `D` in the picture). Each server is
  placed at multiple positions on the ring — its **virtual nodes** —
  so its share of the keyspace is the union of multiple small arcs
  rather than one big one. The more virtual nodes per server, the
  smoother the load distribution.
- **Keys** (`K1`, `K2`, …). A key's position on the ring is
  `hash(key) mod 2³²`. The key lives on the **first server clockwise**
  from its position.

**Why this beats `hash(key) % N`.** In the modulo scheme, the
mapping for every key changes when `N` changes — adding one node
re-maps almost every key. With the ring, adding a new node only steals
keys whose hash-position falls between the new node's position and
its predecessor's — about **1/N of the total** for one virtual node,
similarly proportional in the virtual-nodes case. The other N−1
fractions stay exactly where they were. **That is the entire reason
we use consistent hashing**: it makes resharding an O(1/N) operation
instead of O(N).

Modulo hashing is the alternative — and it's unacceptable for any
live system where adding a shard means moving most of the data.

### 20.3 Per-shard layout

Each shard is a Postgres primary with one or two read replicas. **Writes
go to the primary; reads can hit any replica** (with the small caveat
that we're now eventually consistent for reads). The cache absorbs
most reads anyway, so replica lag is rarely user-visible.

### 20.4 Cross-shard operations

There are essentially none in our design:

- **Resolve** = single shard (the shard that owns `hash(short_code)`).
- **Shorten** = single shard (route to the shard that will own the
  new code).
- **Stats** = single shard (the click-counts DB; reads from there
  alone).

The only multi-shard query is "show me all of my URLs", which is the
owner-centric query. We solve it with a **secondary index** —
either a `user_urls` table sharded by `owner_user_id`, or a side
index in Elasticsearch. For the LLD/HLD interview, mention this as a
real concern that we'd handle with a per-owner index.

### 20.5 The cleanup story

Expired URLs need to be deleted (or marked deleted) at some point.
Two strategies:

**Per-shard cleanup job.** Each shard runs a daily query:

```sql
DELETE FROM urls WHERE expires_at < now() - interval '7 days';
```

Plus the corresponding cache invalidations.

**Time-partitioned table.** If we partition `urls` by `created_at`,
old partitions can be dropped wholesale. Drops in O(1) instead of
row-by-row delete. Works only if most URLs have short TTLs.

We pick the first — simpler, works for any TTL distribution.

## Chapter 21 — Step 3: Deep dive — the analytics side path

Click counts could be a hot write on the URL row. We move them off
the critical path.

### 21.1 Why click counts can't live on the URL row

Every redirect (350K/sec peak) would be a write to the `urls`
table. The DB would melt — and we'd be writing to the same hot rows
(viral URLs) at full peak rate.

Even worse: the URL row is **mostly cached**. A write to that row
invalidates the cache; the next 1,000 reads all miss; cascade
failure.

### 21.2 The pipeline

<pre class="diagram">
  shortener pod ─▶ "click_event" ─▶ Kafka topic (clicks)
       (fire & forget on each resolve)
                                        │
                                        ▼
                              ┌────────────────────┐
                              │ Click aggregator    │ (Flink / Spark
                              │  windowed:          │  streaming)
                              │   1-min windows     │
                              │   per shortCode     │
                              └─────────┬──────────┘
                                        │ (per-window aggregates)
                                        ▼
                              ┌────────────────────┐
                              │ url_click_counts DB │
                              │  total_clicks++     │
                              └────────────────────┘
</pre>

**Reading the diagram, top to bottom.** Three independent stages, each
absorbing the failure modes of the previous:

1. **Resolve emits the event.** The shortener pod returns the 302
   *first*, then asynchronously sends a `click_event` to Kafka. The
   send is fire-and-forget — we don't await its acknowledgment. If
   Kafka is slow or unreachable, the user has already moved on.
2. **Kafka buffers and orders.** Events for the same `short_code`
   land on the same partition (key = `short_code`), so per-URL
   ordering is preserved across many producer pods.
3. **A windowed aggregator (Flink or Spark Streaming)** consumes
   events in 1-minute windows, summing per-URL counts, and writes the
   delta to `url_click_counts`. If the aggregator falls behind, the
   stats endpoint shows slightly stale numbers — acceptable, and
   the system catches up when load eases.

Why the asymmetry matters: **the redirect is in the user's critical
path**; **the click event is on a side path**. Even if the event is
lost in the rare worst case, the user still got their 302 — we
trade analytical perfection for user-visible reliability.

### 21.3 At-least-once vs exactly-once

**Kafka gives at-least-once** by default. The aggregator may see
the same `click_event` twice on a retry.

For click counts, we can be **at-least-once + idempotent**:

```text
key: (short_code, event_id)
on duplicate: ignore
```

Each `click_event` carries a unique `event_id`. The aggregator stores
recent IDs (a Bloom filter or a TTL'd set) to drop duplicates.

For 95% accuracy we don't even need the dedup; we accept the noise.
For accurate billing-grade counts, dedup matters.

### 21.4 Sampling at scale

At Taylor Swift t.co volume, even Kafka can struggle. The mitigation:
**1% sampling on writes** for the top-N viral URLs (above some
threshold). We extrapolate the count by multiplying by 100. Accurate
within ±0.5% at high volume.

This is what real services do — bit.ly's published architecture
samples high-volume URLs.

## Chapter 22 — Step 3 (continued): Multi-region considerations

Our user base is global; a single region is unacceptable for sub-50ms
p99. Two patterns:

### 22.1 Active-active (the goal)

Three regions: US-East, EU-West, Asia-Pacific. Each runs the full
stack (CDN edge, shortener service, Redis cache, URL DB shards). A
write in US-East replicates to EU and Asia within seconds.

**Conflict resolution.** Two writes can't collide because
`short_code` is globally unique (the KGS pool is global, or
per-region KGS pools partition the namespace). Aliases need a global
unique check — done synchronously against a globally-replicated
metadata service, or pessimistically with a brief reservation.

**Replication.** Postgres logical replication, async, ~50 ms cross-
region. Reads can be served from local replicas; "stale by 50 ms"
is invisible.

### 22.2 Active-passive (the simpler version)

One write region; multiple read regions. Writes route to the write
region (small latency penalty); reads served locally.

Failure of the write region causes a brief write outage. Reads
continue serving locally from replicas.

### 22.3 Cross-region cache coherence

A deactivation in US-East must invalidate the EU cache. We use a
**broadcast invalidation** pubsub:

```text
service deactivates → publish to global "url-invalidations" topic
                    → every region's cache subscribes and invalidates
```

Eventual within ~100 ms. The CDN's `max-age=300` still holds —
deactivation isn't instant, and we document that.

### 22.4 The interview-grade summary

| Region pattern | Use when | Trade-off |
|---|---|---|
| Active-active | Global user base, sub-50ms p99 target | Write conflict resolution complexity |
| Active-passive | Mostly single-region traffic | Write region failover is operational |
| Single region | Local product, modest scale | Latency for distant users |

For a "design a URL shortener" interview at FAANG-tier, **active-active
is the expected answer**. Smaller products choose active-passive.

## Chapter 23 — Step 4: Wrap up

Three closers, in this order:

### 23.1 What changes at 10× scale?

10× the writes = 35K req/s. Single-region DB primary handles it.
KGS pool needs to grow to 1M codes; KGS worker count to ~10.

10× the reads = 3.5M req/s. CDN absorbs most; Redis cluster scales
to ~20 nodes; DB read replicas to ~5 per shard.

10× the storage = 73 TB/year. More shards; same model.

**The architecture doesn't change shape.** Same diagram, bigger
numbers. That's the hallmark of a design that's chosen the right
abstractions.

### 23.2 At 100× scale?

100× writes = 350K req/s. Single primary is now the bottleneck.
Sharding writes by region (each region issues from its slice of the
keyspace) keeps each primary at 35K/s.

100× reads = 35M req/s. CDN absorbs ~99% (the head distribution
becomes sharper at scale); Redis 50-node cluster; DB sees a few
million per second from misses.

100× storage = 730 TB/year. Many shards (40+); tiered storage (hot
on SSD, cold on HDD).

### 23.3 What's out of scope for this design

We chose to leave out:

- **Malware scanning** of the long URL. Real services run a
  background scanner that adds URLs to a blocklist; we'd 404 them
  going forward.
- **Custom domains.** A real product offers `co.acme/...` for
  branded shorteners — adds a routing layer.
- **User-facing dashboards.** A frontend over the stats endpoint.
- **Detailed audit trails.** Who changed what when. Needed for
  enterprise customers.
- **Compliance** (GDPR, CCPA, etc.). Click event data is PII-ish;
  needs careful retention and deletion handling.

Saying these out loud signals you can see the system's edges, not
just its core.

### 23.4 Failure modes — one-line answers

A senior interviewer ends with "what happens if X fails?". Have a
one-line answer for each.

| If this fails | What happens |
|---|---|
| One shortener pod | LB routes around it; clients see no impact |
| All shortener pods | API down; CDN serves cached redirects |
| KGS | Local pod batches keep shorten working for ~30s; then writes fail |
| Redis cache | Falls back to DB; latency spikes; CDN absorbs most reads |
| One DB shard primary | Affected slice of codes pauses writes; reads from replicas |
| The entire URL DB | Reads served from cache for popular URLs; writes fail; outage |
| Kafka | Click events fail to enqueue; counts pause; user redirects unaffected |
| CDN | Origin sees all traffic; Redis cluster carries it; latency rises |
| Cross-region replication | Each region operates independently; convergence delayed |

### 23.5 The trade-off summary table

| Choice | Take | Pay |
|---|---|---|
| Pool-based KGS | No collisions; fast; simple | One more service to operate |
| CDN + Redis + DB layered cache | 99% read absorption | Three-layer invalidation story |
| Hash-shard on `short_code` | Even load, single-shard reads | No code-range queries (we need none) |
| 302 redirects | Re-fetched every visit; we count clicks | CDN can still cache for `max-age` |
| Kafka click events | Resolve stays sub-ms | One more pipeline to monitor |
| Active-active multi-region | Sub-50ms p99 globally | Complex replication + conflict handling |
| Cache-aside | Simple; cache is a hint | Invalidation on update is the price |

That table is the interview's closing slide. If you can articulate
all seven trade-offs in one breath, you've understood the design.
