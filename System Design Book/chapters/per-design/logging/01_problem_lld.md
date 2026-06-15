<div class="title-page">
<div class="title">Logging Framework</div>
<div class="subtitle">A Complete System Design — LLD + Scaling to a Centralized Log Pipeline</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

A logging framework is the cleanest possible vehicle for the
**Chain of Responsibility** pattern, plus a textbook chance to
discuss **separation of concerns**: *should this be logged?*
(level filtering) and *where should it be written?* (destination)
are two independent axes.

# Part I — The Problem

## Chapter 1 — What a logger does

```text
logger.debug("connecting to db")        → maybe filtered
logger.info("server started on :8080")  → console
logger.warn("disk usage at 85%")        → console + alert?
logger.error("failed to write cache")   → console + file
```

A logger:
- Categorizes by **level** (DEBUG / INFO / WARN / ERROR).
- Routes to **destinations** (console, file, network).
- Filters by a **threshold** (don't log DEBUG in prod).

## Chapter 2 — Requirements

### Functional
- Levels DEBUG, INFO, WARNING, ERROR (severity-ordered).
- Route by level (ERROR → file; others → console).
- Threshold for noise suppression.
- Extensible: add new sinks without changing the chain.

### Non-functional
- **Cheap** when filtered out.
- **Thread-safe**.

### Out of scope
- Distributed logging pipeline (covered in scale-up).
- Structured logging schemas (mention as extension).

## Chapter 3 — One sentence

> *"A small logger using Chain of Responsibility (one processor
> per level) + Strategy (Appender) for destinations + Facade
> (Logger) for callers."*

# Part II — Low-Level Design

## Chapter 4 — The class diagram

```text
                ┌──────────────────┐
                │ LogLevel (enum)  │
                │  DEBUG (1)       │
                │  INFO (2)        │
                │  WARNING (3)     │
                │  ERROR (4)       │
                └──────────────────┘

                ┌──────────────────┐
                │ Appender         │ Strategy interface
                │  append(level,   │
                │         message) │
                └────────┬─────────┘
                         │
                ┌────────┼────────┐
                ▼        ▼        ▼
           Console   File   (Network / S3 / ...)
           Appender Appender

                ┌──────────────────────────────┐
                │ LogProcessor (abstract)      │ CoR
                │  level                        │
                │  appender                     │
                │  next                         │
                │  ────                         │
                │  log(requested, message)      │
                └────────┬─────────────────────┘
                         │
              ┌──────────┼──────────┬──────────┐
              ▼          ▼          ▼          ▼
        DebugProc.   InfoProc.  WarnProc.   ErrorProc.

                ┌──────────────────┐
                │ Logger (facade)  │
                │  chain            │
                │  minLevel         │
                │  ────             │
                │  debug, info,     │
                │  warn, error      │
                └──────────────────┘
```

**Reading the diagram.** Three patterns on three axes:

- **CoR (LogProcessor)** decides *whose problem is this?* (level
  routing).
- **Strategy (Appender)** decides *how/where do I write?*
  (destination).
- **Facade (Logger)** gives callers a clean four-method surface.

## Chapter 5 — Code walkthrough

### 5.1 The `LogProcessor` base

```java
public abstract class LogProcessor {
    private final LogLevel level;
    private final Appender appender;
    private LogProcessor next;

    protected LogProcessor(LogLevel level, Appender appender) {
        this.level = level;
        this.appender = appender;
    }

    public LogProcessor setNext(LogProcessor next) {
        this.next = next;
        return next;   // chainable
    }

    public void log(LogLevel requested, String message) {
        if (requested == level) {
            appender.append(requested, message);
        } else if (next != null) {
            next.log(requested, message);
        }
    }
}

public class DebugProcessor   extends LogProcessor { /* super(DEBUG, ...) */ }
public class InfoProcessor    extends LogProcessor { /* super(INFO, ...) */ }
public class WarningProcessor extends LogProcessor { /* super(WARNING, ...) */ }
public class ErrorProcessor   extends LogProcessor { /* super(ERROR, ...) */ }
```

**Three things to call out:**

1. **Exact-level match.** Each processor handles ONE level; others
   pass through.
2. **`setNext` returns `next`** so wiring is fluent:
   `chain.setNext(info).setNext(warn).setNext(error)`.
3. **Each link carries its OWN appender** — that's why ERROR can
   go to a file while INFO goes to console, without coordinating
   anything else.

### 5.2 The `Appender` and concretes

```java
public interface Appender {
    void append(LogLevel level, String message);
}

public class ConsoleAppender implements Appender {
    public void append(LogLevel level, String message) {
        System.out.println("[" + level + "] " + message);
    }
}

public class FileAppender implements Appender {
    private final List<String> buffer = new ArrayList<>();
    public void append(LogLevel level, String message) {
        buffer.add("[" + level + "] " + message);
    }
    public void dump() {
        buffer.forEach(System.out::println);
    }
}
```

Adding a `KafkaAppender` is a one new class. **The processor
doesn't know or care about destinations.**

### 5.3 The `Logger` facade

```java
public class Logger {
    private final LogProcessor chain;
    private final LogLevel minLevel;

    public Logger(LogProcessor chain, LogLevel minLevel) {
        this.chain = chain;
        this.minLevel = minLevel;
    }

    public void debug(String m) { log(LogLevel.DEBUG, m); }
    public void info(String m)  { log(LogLevel.INFO, m); }
    public void warn(String m)  { log(LogLevel.WARNING, m); }
    public void error(String m) { log(LogLevel.ERROR, m); }

    private void log(LogLevel level, String message) {
        if (level.getSeverity() < minLevel.getSeverity()) return; // filter
        chain.log(level, message);
    }
}
```

**The threshold filter happens BEFORE the chain.** This is the
**cheap fast path** — DEBUG in production is rejected
immediately without paying the chain-walk cost.

### 5.4 Wiring the chain

```java
Appender console = new ConsoleAppender();
FileAppender errorFile = new FileAppender();

LogProcessor chain = new DebugProcessor(console);
chain.setNext(new InfoProcessor(console))
     .setNext(new WarningProcessor(console))
     .setNext(new ErrorProcessor(errorFile));

Logger logger = new Logger(chain, LogLevel.INFO);

logger.debug("connecting...");   // dropped (below threshold)
logger.info("server started");   // → console
logger.warn("disk at 85%");      // → console
logger.error("cache write");     // → file (not console)
```

**Each level can have its own destination.** No conditionals; no
sprinkled `if`s. The chain pattern absorbs the dispatch.

## Chapter 6 — Why exact match, not "≥ level"

Two CoR shapes for logging:

| Shape | Each handler logs if… | Effect |
|---|---|---|
| **Exact match** | `requested == this.level` | One destination per level. Crisp. |
| **Threshold** | `requested.severity >= this.level` | Every handler ≥ threshold logs. Multiple destinations per call. |

The exact-match version reads cleaner for teaching. For **multi-
sink routing in production** you'd use threshold; or attach a list
of appenders to each level.

## Chapter 7 — Concurrency

Each level's append is independent. `ConsoleAppender` writes to
`System.out` which is line-buffered and thread-safe.
`FileAppender` should use `Collections.synchronizedList` (or a
concurrent collection) for its buffer.

```java
private final List<String> buffer = Collections.synchronizedList(new ArrayList<>());
```

No race conditions in the chain itself — each call is a method
invocation on independent state.

## Chapter 8 — Tests

| Scenario | Assertion |
|---|---|
| `logger.debug` with threshold=INFO | Dropped before chain |
| `logger.info` | Console output |
| `logger.error` with ERROR → file | File buffer has the message |
| 1000 concurrent logs | No corruption; all messages present |

## Chapter 9 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Exact-level CoR | Clean routing | Multi-sink needs different shape |
| Appender Strategy | New sinks drop in | One interface |
| Threshold filter on facade | Cheap fast path | Two filters to think about |
| Per-level appender | Independent destinations | More memory |

# Part III — Scaling to a Centralized Log Pipeline

## Chapter 10 — From one process to ELK / Loki

The LLD's CoR + appenders runs inside **one process**. The
distributed version is **ELK / Loki / Datadog**: millions of log
lines per second across thousands of services.

### 10.1 Architecture

```text
service ──▶ local sidecar agent (Fluent Bit) ──┐
                                                  │
                                                  ▼
                                          ┌───────────────┐
                                          │ Kafka topics  │
                                          │ per service / │
                                          │ severity      │
                                          └──────┬────────┘
                                                  │
                              ┌───────────────────┼─────────────┐
                              ▼                   ▼             ▼
                      ┌──────────────┐    ┌─────────────┐ ┌──────────┐
                      │ Index pipe   │    │ Cold store  │ │ Alerting │
                      │ → ES / Loki  │    │ (S3 parquet)│ │ pipeline │
                      └──────────────┘    └─────────────┘ └──────────┘
```

### 10.2 The interesting problems

**Lossy collection done right.** You cannot back-pressure your
service for logging — services must not slow down because the log
pipeline is congested. The pattern:
- Local in-process queue (bounded) — overflows DROP debug/info,
  PRESERVE warn/error.
- Local sidecar batches and forwards to Kafka.
- Kafka topic per severity: separate partitions so ERROR burst
  isn't queued behind DEBUG flood.

**This is the LLD's level-based routing, expressed as topology
instead of in-process chain links.**

**Sampling.** At 1M lines/sec, you can't index every line:
- Always index ERROR and WARN.
- Sample INFO/DEBUG at 1%.
- Trace-driven sampling: when a trace is sampled, keep all its
  lines even debug.

**Structured logging.** Every modern logger emits JSON:

```json
{"ts":"2026-05-28T09:30:00Z", "lvl":"ERROR", "svc":"checkout",
 "trace_id":"abc123", "msg":"failed to capture payment", "err":"timeout"}
```

Every field is indexable. **The LLD's templating idea generalizes:
fields are the truth, message is just one field.**

**Hot vs cold storage.**

| Tier | Where | What |
|---|---|---|
| Hot (0–30 days) | Elasticsearch / Loki | Full-text searchable |
| Cold (30d–1y) | S3 with Parquet | Scanned with Presto / Athena |
| Archive (1y+) | S3 Glacier | Compliance only |

### 10.3 What the LLD taught that still matters

- **Appender abstraction** is exactly what shows up at the
  sidecar: pluggable destinations.
- **Threshold filter on the source** is still the cheap fast path.
- **One destination per level** is restrictive in production;
  modern setups fan out via topic-per-severity.

## Chapter 11 — Wrap-up

**What survives**: the level + appender abstractions. The chain
dissolves into a Kafka topology; the appenders become Fluent Bit
output plugins.

## Chapter 12 — Revision card

<div class="revision" markdown="1">

**Revision card — Logging Framework**

**LLD**
- **Chain of Responsibility** routes by level (one processor per
  level).
- **Strategy (Appender)** decides destination (console, file, ...).
- **Facade (Logger)** is the call site, with a **threshold
  filter** as the cheap fast path.
- Each link carries its own appender → ERROR to file, INFO to
  console independently.

**Scale-up (centralized log pipeline)**
- Local sidecar (Fluent Bit) → Kafka (topic per severity) → ES /
  Loki + cold S3.
- Lossy with priority preservation (drop DEBUG first).
- Trace-driven sampling: keep all logs for sampled traces.
- Structured JSON; fields drive search.

**Hard parts**: separation of concerns — *whether* (CoR) vs
*where* (Strategy).

</div>

## Chapter 13 — Elevator pitch

> *"Chain of Responsibility routes log messages by level: one
> LogProcessor per level (DEBUG → INFO → WARN → ERROR). Each
> carries its own Appender (Console, File, ...), so ERROR can go
> to a file while INFO goes to console. A Logger facade with a
> threshold filter (cheap fast path) is the callsite. At
> scale, this becomes a sidecar → Kafka (per-severity topic) →
> ES + cold S3 pipeline; lossy with priority preservation;
> trace-driven sampling."*
