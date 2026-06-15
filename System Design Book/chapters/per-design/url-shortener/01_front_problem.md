<div class="title-page">
<div class="title">URL Shortener</div>
<div class="subtitle">A Complete System Design — LLD to Production HLD</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

This book is one of a set: **one full-length design per book**, from the
object model on a single machine to the production architecture serving a
global user base. We pick a problem — here, URL shortening — and follow it
all the way down both ladders: the **LLD** ladder (objects, patterns,
concurrency, tests) and the **HLD** ladder (services, data, sharding,
caching, failure modes).

The two ladders meet in the middle. The Java class that decrements a
counter in our LLD becomes a Lua script on a Redis cluster in the HLD.
The `synchronized` block that prevents two threads from grabbing the
same code becomes a sharded write path that prevents two regions from
issuing the same `shortCode`. The shape of the answer survives the
change in scale — and seeing that survival, over and over, is what
"understanding system design" actually means.

We follow **Alex Xu's four-step framework** for the HLD half:

1. **Understand the problem** and establish design scope.
2. **Propose a high-level design** and get buy-in.
3. **Design deep dive** into the one or two pieces that dominate.
4. **Wrap up** with trade-offs and what changes at the next order of
   magnitude.

For the LLD half we follow the **six-step playbook** from the
companion volumes: scope → nouns → behaviors → pattern → API → hard
part.

> **Who this book is for.** Engineers preparing for L4/L5 system-design
> rounds at strong product companies (4 YOE-ish). Enough depth to
> answer the curveball follow-ups; tight enough prose to actually
> revise from the night before.

## How to use this book

- **Part I (Problem)** sets the stage — what we're building, what we're
  not, and the numbers that drive every later decision. Read once
  carefully; refer back when an interviewer says "but what if we had 10×
  the writes?".
- **Part II (LLD)** is the carve-up-the-objects half. Class diagram,
  Strategy for code generation, the actual repo code walked line by
  line, concurrency, tests.
- **Part III (HLD)** is the Alex-Xu-style production architecture:
  full API contract, schema with every index justified, then a deep
  dive into the three things that dominate this problem (ID
  generation, caching the 100:1 read pile, sharding).
- **Part IV (Operations)** is the part most candidates skip: failure
  modes, monitoring, capacity, migration. It's the difference between
  "could pass the round" and "obviously a senior engineer."
- **Part V (Revision)** is the night-before pass: comparison with real
  systems (TinyURL, bit.ly, t.co), an interview cheat sheet, the
  one-page revision card.

# Part I — The Problem

## Chapter 1 — What a URL shortener actually is

Picture the user's whole interaction with the system:

```text
1. User has a long URL:
       https://example.com/2026/05/an-article-with-a-very-long-slug
       ?utm_source=newsletter&utm_campaign=spring
       &ref=jane-doe&fbclid=abcDEF1234567

2. User submits it to our service.
3. Service returns:
       https://sh.rt/aB3xQ

4. Anyone visiting https://sh.rt/aB3xQ in a browser, an email, an SMS,
   a QR code, an Instagram bio — anywhere — is redirected to the long
   URL via an HTTP 302.
```

That's the entire user-visible contract. Eight characters in;
180 characters out — and a redirect that has to keep working for years.

### Why URL shorteners matter

The reasons we shorten URLs are practical:

- **Character limits.** Twitter / SMS used to cap message length; even
  today a short URL leaves room for actual content.
- **Aesthetics.** A short link in a slide or printed ad doesn't break
  the layout.
- **QR codes.** A QR code encoding 200 characters is dense and slow to
  scan; the same QR with 25 characters is small and reliable.
- **Attribution and analytics.** Each shortened URL has a unique code,
  which means each click is countable, attributable, and split by
  source.
- **Indirection.** The destination of `https://sh.rt/aB3xQ` can change
  later (an A/B test, a campaign redirect) without changing what was
  printed on the brochure.
- **Privacy / tracking strip.** Long URLs often carry tracking
  parameters; a short URL hides them from over-the-shoulder
  observation.

### Famous examples

The market has clean reference points:

| Product | Short domain | Notable property |
|---|---|---|
| **TinyURL** (2002) | tinyurl.com | The original; the model everyone follows |
| **bit.ly** | bit.ly | The most-studied — public talks on its architecture |
| **t.co** | t.co | Twitter's internal; every tweet's link is rewritten |
| **goo.gl** | goo.gl | Google's; sunset in 2018 |
| **buff.ly, ow.ly** | various | Social-media-management tools |
| **Wikipedia's `w.wiki`** | w.wiki | Single-purpose, low-traffic |

Each of these answers the same six questions slightly differently. We'll
spend Part III answering them for our service, then revisit the others
in Part V to see where their decisions diverge.

### The system from a thousand feet

```text
                writes (a few thousand per second)
    user ─▶ shorten ─▶ store ─▶ return short code

                reads (a few hundred thousand per second)
    visitor ─▶ resolve short code ─▶ look up long URL ─▶ HTTP 302
```

This asymmetry — reads massively outnumber writes — is the single
most important fact about URL shorteners. Everything else falls out
of it.

## Chapter 2 — Clarifying requirements (Alex Xu, Step 1)

The first thing a strong candidate does in any system design round is
prune the problem. You will not "design a URL shortener" — you will
design *this* URL shortener, with these features, at this scale, with
these constraints. The interview win in the first three minutes is to
ask the questions, get the answers, and write them down.

### Functional requirements

These are the verbs the system must support.

**Must-have**

- **Shorten** a long URL → return a short code (and the full short URL).
- **Resolve** a short code → 302 redirect to the long URL.
- The same short code must always resolve to the same URL for its lifetime
  (idempotent).

**Should-have**

- **Custom aliases**: the user picks the short code (`/my-talk` instead of
  a random `/aB3xQ`).
- **Expiration**: the short URL has a TTL; after that, it 404s.
- **Click analytics**: how many times the short URL was visited, optionally
  with breakdowns (referrer, country, day).

**Nice-to-have (out of scope for the core design)**

- User accounts and per-user dashboards.
- Edit/replace the long URL of an existing short code.
- Custom domains (so a company can shorten with `co.acme/...`).
- Spam / malware scanning of the long URL.
- Password-protected short URLs.

> **The two-sentence summary** every candidate should be able to
> produce on the whiteboard, in your own words:
>
> *"The system maps a long URL to a short code, redirects on the short
> code, and supports optional custom aliases, expiration, and click
> counts. Reads are about 100× writes; we want sub-50ms p99 on resolve
> and high availability."*

### Non-functional requirements

These are the qualities the system must have. They shape the design
far more than the functional list.

| Quality | Target | Why it matters |
|---|---|---|
| **Read availability** | 99.99% (≈ 52 min/yr) | Short URLs in printed ads / billboards / QR codes must not 404 |
| **Write availability** | 99.9% (≈ 8.7 hr/yr) | Tolerable for `POST /urls` to be down briefly; users can retry |
| **Read latency** | p99 < 50 ms globally | Click → redirect is on the user-experience critical path |
| **Write latency** | p99 < 500 ms | The user is at the form, willing to wait briefly |
| **Read scale** | 100K req/s avg, 350K req/s peak | Drives the cache + CDN strategy |
| **Write scale** | ~1K req/s avg, ~3.5K req/s peak | Drives the ID-gen approach |
| **Durability** | No URL loss after the API has acknowledged it | Money lost if a shortener "forgets" a URL printed on a brochure |
| **Consistency** | Eventual on counts; strong on the URL→code mapping | Click counts can lag by seconds; the redirect cannot ever serve the wrong URL |

> **Naming the dominant qualities in one sentence** is the single most
> useful skill in HLD interviews. For this design:
>
> *"This is a read-heavy, mostly-static, highly-available system with
> strong read availability and eventual consistency on the analytics
> path."*

That sentence is the design's compass. If you ever find yourself
proposing a feature that breaks one of those four words — *read-heavy,
mostly-static, highly-available, eventually-consistent on analytics* —
something's wrong.

### Assumptions worth calling out

A senior candidate volunteers their assumptions; a junior one waits to
be asked. Assumptions for this design:

1. **A short code is 7 characters of base62** (`A–Z`, `a–z`, `0–9`).
   62⁷ ≈ 3.5 trillion codes — more than enough for years.
2. **No retroactive mutation.** Once a short code is issued, its
   long URL is fixed. (Edit-in-place is a separate feature we're not
   building.)
3. **No PII or auth in the short URL itself.** The short URL is a
   public, dumb redirect.
4. **The long URL is validated for syntactic correctness only.** We do
   not visit it; spam/malware scanning is out of scope (mentioned as a
   real-world add-on in Part V).
5. **HTTP 302 (not 301).** A 301 is permanent and aggressively cached
   by browsers; we want to keep control of the redirect (e.g., for A/B
   tests later). The downside: browsers re-resolve on every click,
   which our cache absorbs.
6. **A click is just a successful resolve.** No bot filtering at the
   redirect time; analytics happens on a side path.
7. **Codes are case-sensitive.** Without this, base62 collapses to
   base36 and we lose meaningful keyspace.
8. **No tenant isolation in this version** — a single global keyspace
   for all users.

### Out of scope (and why)

| Excluded feature | Why we're leaving it out |
|---|---|
| Account/login flows | Adds an entire identity service; not the core problem |
| Custom domains | One more routing layer on every read; can be retrofitted |
| Editable long URL | Breaks "shortcode → URL is permanent" assumption; separate API |
| Malware scanning | A whole pipeline; mentioned as a real-world layer in Part V |
| Geographic data residency | Complicates ID sharding; doable but a stretch goal |
| Multi-tenant ACL | Belongs in a separate auth layer in front of our API |

Saying these out loud earns credibility — you've shown you can see the
system's edges, not just its core.

## Chapter 3 — Back-of-envelope estimation

Three numbers decide the entire architecture. We compute them out
loud. If you remember nothing else from this book, remember these
three computations:

### The first number: write QPS

> **100M new URLs are shortened per day** (a realistic mid-scale
> consumer service).

Compute:

```text
seconds per day = 86,400
average write QPS = 100,000,000 / 86,400 ≈ 1,160 req/s
peak factor = 3× (typical for consumer apps; mornings, lunch, evenings)
peak write QPS ≈ 3,500 req/s
```

3,500 writes per second is **comfortable**. A single beefy SQL primary
can do this; any modern key-value store can absorb it without breaking
a sweat. **Writes are not where the design will get hard.**

### The second number: read QPS — the 100:1 ratio

> The single most important number in this design.

Empirically, URL shorteners see roughly **100 reads per write**. The
reason: a shortened URL is often clicked many times (an email blast, a
viral tweet, an ad campaign). Some URLs go viral and are clicked
millions of times.

```text
average read QPS = 100 × write QPS ≈ 116,000 req/s
peak read QPS ≈ 3× = 350,000 req/s
```

350K req/s is **a serious number**. A single SQL primary cannot serve
this. The entire design pivots on:

- a **CDN** at the front that absorbs the head of the distribution,
- a **distributed cache (Redis)** for the middle,
- a **sharded database** seeing only the tail.

If you can articulate this — *"reads are 100× writes; the CDN absorbs
the head, Redis the middle, the DB sees the misses"* — you've passed
the interview's first hurdle.

### The third number: storage

> How much data does this system accumulate, and over what time horizon?

Per-record storage:

| Field | Bytes |
|---|---|
| `short_code` (7 chars base62) | 7 |
| `long_url` (avg URL length) | 100 |
| `created_at` (timestamp) | 8 |
| `expires_at` (nullable timestamp) | 8 |
| `owner_id` (nullable) | 8 |
| `alias` (nullable, avg 10 chars) | 10 |
| overhead, indexes, padding | ~60 |
| **per record** | **~200 B** |

Yearly accumulation:

```text
records per year = 100,000,000 × 365 ≈ 36.5 billion
storage per year = 36.5B × 200 B ≈ 7.3 TB / year

10-year storage = ~73 TB
```

A few terabytes per year, ~tens of terabytes over a decade. **Storage
is moderate** — not the dominant constraint. One sharded SQL cluster
(say, 8 shards × 10 TB each) covers a decade.

### Sanity-checking the keyspace

We assumed 7-char base62 codes. Let's confirm the keyspace doesn't
exhaust:

```text
62¹ = 62
62² = 3,844
62³ ≈ 238K
62⁴ ≈ 14.8M
62⁵ ≈ 916M
62⁶ ≈ 56.8 billion
62⁷ ≈ 3.5 trillion
62⁸ ≈ 218 trillion
```

At 100M new URLs per day, the **62⁷** keyspace lasts:

```text
3,500,000,000,000 / 100,000,000 = 35,000 days ≈ 96 years
```

7 chars is comfortable for the realistic horizon. We could go to 8 if
the service hits Twitter-tier scale, but until then, 7 is right.

### The cache memory question

How big is the cache we'd actually want?

URL access distributions are famously long-tail. Roughly 20% of URLs
account for 80% of reads (the Pareto rule applies). Of our daily 100M
new URLs:

- ~20M are "warm" in any given week.
- Average warm-set size at any time: ~50M URLs (rough).

Per-entry in Redis: ~250 B (short_code key + serialized record value
+ Redis overhead).

```text
working-set memory = 50M × 250 B ≈ 12.5 GB
```

**12.5 GB** — comfortable for a small Redis cluster. Add 2× for
replication and headroom → **~25 GB across a cluster of 5 nodes**.

### What these numbers tell us

Three observations that pre-decide most of the architecture:

1. **Writes are easy.** 3.5K req/s peak — no fancy infrastructure
   needed for the write path. The hard problem on writes is *which
   short code to issue*, not *how to absorb the load*.
2. **Reads are hard.** 350K req/s peak demands CDN + Redis + sharded
   DB. We will spend a chapter each on the cache strategy and the
   sharding strategy.
3. **Storage is moderate.** Tens of terabytes over a decade. Sharded
   SQL handles it.

These three observations will be on the whiteboard at every later
decision point.

### Three more numbers worth knowing

You'll often be asked one of these as a follow-up:

| Number | Order of magnitude |
|---|---|
| Bandwidth in (writes) | 3,500 × ~200 B = **700 KB/s** in |
| Bandwidth out (reads) | 350,000 × ~100 B (the redirect's Location header) = **35 MB/s** out |
| Cache hit rate target | **95%** (then DB sees 5% of reads = ~17K req/s peak) |

35 MB/s of outbound HTTP is easy at the edge (CDN absorbs); 17K req/s
to the DB is comfortable for one primary with read replicas.

## Chapter 4 — One sentence to summarize Part I

If you reduce everything in Part I to one sentence — and a senior
interviewer often asks you to — it is:

> *"We're building a read-heavy, eventually-consistent-on-analytics
> URL shortener that maps 200 B records via 7-character base62 codes,
> sees ~3.5K writes/sec and ~350K reads/sec at peak, and accumulates a
> few terabytes per year — so the design pivots on caching the read
> path and choosing the right ID-generation strategy on the write
> path."*

That sentence is the elevator pitch for everything in Parts II–V.
