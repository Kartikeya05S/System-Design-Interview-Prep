# Part II — Low-Level Design

The LLD is a single-process crawler. Useful as a prototype, as the
per-shard worker in the HLD, and to understand the moving parts
before scaling them.

## Chapter 5 — The six-step playbook

1. **Scope.** One process. Crawl a list of URLs; extract links;
   respect robots; dedup; store content.
2. **Nouns.** `URL`, `Page`, `Fetcher`, `Parser`, `Dedup`,
   `Frontier`, `RobotsCache`, `Crawler`.
3. **Behaviors.** `crawler.addSeed(url)`,
   `crawler.run()` (the main loop), `frontier.next()`,
   `fetcher.fetch(url)`, `parser.parse(html)`,
   `dedup.contains(url)`.
4. **Pattern.** **Producer-consumer** (parser produces new URLs;
   frontier consumes; fetchers consume from frontier).
5. **API.** Above + getStats.
6. **Hard part.** **Politeness** + **dedup** while keeping the
   queue moving.

## Chapter 6 — The class diagram

```text
                ┌──────────────────────────┐
                │ Crawler                  │
                │  frontier                 │
                │  fetcher                  │
                │  parser                   │
                │  dedup                    │
                │  contentStore             │
                │  robotsCache              │
                │  ──────────               │
                │  addSeed(url)             │
                │  run()                    │
                └─────────┬───────────────┘
                          │
       ┌──────────────────┼──────────────────────┐
       ▼                  ▼                      ▼
   ┌──────────┐     ┌─────────────┐       ┌────────────────┐
   │ Frontier │     │ Fetcher     │       │ Parser          │
   │ queue    │     │  fetch(url) │       │  parse(html)    │
   │ next()   │     │  + politeness│       │  → extractLinks │
   │ add(url) │     └─────────────┘       └────────────────┘
   └──────────┘

       ┌──────────┐     ┌────────────────────┐
       │ Dedup    │     │ RobotsCache        │
       │ Bloom set│     │ host → robots.txt  │
       │ contains │     │ TTL                │
       │ add      │     └────────────────────┘
       └──────────┘
```

**Reading the diagram.** Six classes; each does one thing. The
**Crawler** is the orchestrator running the main loop.

The signature pattern is **producer-consumer** (parser produces
new URLs; frontier consumes them; fetchers consume from frontier).

## Chapter 7 — Code walkthrough

### 7.1 The main loop

```java
public void run() {
    while (running) {
        URL url = frontier.next();        // blocks if empty
        if (url == null) break;            // graceful shutdown

        if (dedup.contains(url)) continue; // already seen
        dedup.add(url);

        if (!isAllowedByRobots(url)) continue;

        Page page = fetcher.fetch(url);
        if (page == null) {
            // Schedule retry or log; move on
            continue;
        }

        contentStore.save(page);

        List<URL> links = parser.parse(page.getHtml());
        for (URL link : links) {
            if (!dedup.contains(link)) {
                frontier.add(link);
            }
        }
    }
}
```

**Six steps**, each clear:
1. Pull next URL from frontier.
2. Dedup check; skip if seen.
3. robots.txt check; skip if disallowed.
4. Fetch.
5. Save content.
6. Parse; enqueue new links.

The main loop is intentionally simple. **All the complexity is in
the components.**

### 7.2 The `Frontier`

```java
public class Frontier {
    private final BlockingQueue<URL> queue = new LinkedBlockingQueue<>();
    private final Map<String, Long> nextAllowedFetchByHost = new HashMap<>();
    private static final long POLITENESS_DELAY_MS = 1000;

    public void add(URL url) {
        queue.offer(url);
    }

    public URL next() {
        while (true) {
            URL url = queue.poll();         // non-blocking
            if (url == null) {
                Thread.sleep(100);          // wait for new URLs
                continue;
            }
            String host = url.getHost();
            long now = System.currentTimeMillis();
            Long nextAllowed = nextAllowedFetchByHost.get(host);
            if (nextAllowed != null && now < nextAllowed) {
                queue.offer(url);            // requeue for later
                continue;
            }
            nextAllowedFetchByHost.put(host, now + POLITENESS_DELAY_MS);
            return url;
        }
    }
}
```

**Two responsibilities:**
1. **Queue management** — URLs in / URLs out.
2. **Per-host politeness** — track when we last fetched from each
   host; requeue if too soon.

The simple version requeues to the back of the queue. **HLD has
per-host sub-queues** for better behavior.

### 7.3 The `Dedup`

```java
public class Dedup {
    private final BloomFilter<String> bloom = new BloomFilter<>(
        100_000_000, 0.01);   // 100M URLs, 1% FPR
    private final Set<String> exactSet = ConcurrentHashMap.newKeySet();

    public boolean contains(URL url) {
        String key = url.canonical();
        return bloom.mightContain(key) && exactSet.contains(key);
    }

    public void add(URL url) {
        String key = url.canonical();
        bloom.put(key);
        exactSet.add(key);
    }
}
```

**Two-tier**: a Bloom filter for the fast path (most URLs we've
never seen — Bloom returns false → skip the Set lookup). The
exact Set handles the false-positive case.

**At HLD scale**, the exact Set is too big; we use the Bloom
filter alone and accept the 1% false-positive rate. A false
positive means we don't re-crawl a URL that we should — acceptable.

### 7.4 The `Fetcher`

```java
public class Fetcher {
    private final HttpClient http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .build();

    public Page fetch(URL url) {
        HttpRequest req = HttpRequest.newBuilder()
            .uri(url.toUri())
            .timeout(Duration.ofSeconds(10))
            .header("User-Agent", "MyBot/1.0")
            .header("Accept", "text/html,application/xhtml+xml")
            .GET()
            .build();
        try {
            HttpResponse<String> resp = http.send(req,
                BodyHandlers.ofString());
            if (resp.statusCode() != 200) return null;
            return new Page(url, resp.body(),
                            resp.headers().firstValue("Content-Type").orElse(""));
        } catch (Exception e) {
            return null;
        }
    }
}
```

**Standard HTTP fetch** with timeout. Returns the page or null
on failure.

**HLD adds:** retry with back-off; redirect handling; user-agent
rotation; per-host budgets; cookie handling; JavaScript rendering
via headless browser tier.

### 7.5 The `Parser`

```java
public class Parser {
    public List<URL> parse(String html) {
        List<URL> links = new ArrayList<>();
        // Use a real HTML parser like jsoup in production
        Document doc = Jsoup.parse(html);
        for (Element a : doc.select("a[href]")) {
            String href = a.attr("abs:href");   // absolute URL
            try {
                links.add(new URL(href));
            } catch (Exception ignored) {}
        }
        return links;
    }
}
```

**Use a real HTML parser** (jsoup, BeautifulSoup) — not regex.
HTML is too irregular for regex to be reliable.

`abs:href` resolves relative URLs against the page's base URL.

### 7.6 The `RobotsCache`

```java
public class RobotsCache {
    private final Map<String, RobotsTxt> cache = new ConcurrentHashMap<>();
    private static final long TTL_MS = 24L * 60 * 60 * 1000;

    public boolean isAllowed(URL url, String userAgent) {
        String host = url.getHost();
        RobotsTxt rules = cache.get(host);
        if (rules == null || rules.isExpired()) {
            rules = fetchAndCache(host);
        }
        return rules.allows(userAgent, url.getPath());
    }
}
```

**Cache `robots.txt` per host with 24-hour TTL.** Avoid fetching
it on every URL.

## Chapter 8 — Concurrency

| Race | LLD fix | HLD equivalent |
|---|---|---|
| Multiple workers fetching | Shared frontier + dedup | Distributed frontier with shard ownership |
| Politeness across workers | Shared `nextAllowedFetchByHost` | Per-host queues with lease |
| Dedup updates | `ConcurrentHashMap` + Bloom | Distributed Bloom (per-shard) |
| Robots cache concurrent | `ConcurrentHashMap` | Same model |

The LLD's single-process politeness uses a shared map; the HLD
distributes the frontier across nodes with each owning specific
hosts.

## Chapter 9 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Bloom + exact dedup | Fast common case | Exact set may not scale at LLD level |
| Single-queue politeness | Simple, works | Wastes work requeueing |
| Synchronous fetch | Easy to reason about | One slow host blocks one worker |
| jsoup HTML parser | Correct | Slower than regex (but regex is wrong) |
| In-memory only | Fast | Lost on restart; HLD persists |

## Chapter 10 — Wrap-up

Five things on the whiteboard:

1. **Six components.** Frontier, Fetcher, Parser, Dedup,
   RobotsCache, Crawler.
2. **Main loop**: pull → dedup → robots → fetch → save → parse →
   enqueue.
3. **Politeness** enforced via per-host cooldown.
4. **Bloom + exact** for dedup.
5. **Hard part**: scale + politeness. LLD solves with single
   queue; HLD distributes.

The LLD's component model survives to HLD. Each component becomes
its own distributed service.
