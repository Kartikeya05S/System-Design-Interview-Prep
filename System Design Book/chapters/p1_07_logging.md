# Logging Framework

A small logger is the cleanest possible vehicle for the **Chain of
Responsibility** pattern, and a textbook chance to talk about
**separation of concerns**. The two questions hiding inside any log call —
*should this be logged?* and *where should it be written?* — are different
problems and should be different objects.

## Requirements

- Levels: **DEBUG, INFO, WARNING, ERROR** (ordered).
- Route different levels to different destinations (e.g., DEBUG/INFO to
  console; ERROR to a file).
- A simple developer API: `logger.info("...")`, `logger.error("...")`.
- A **minimum-level threshold** — below it, drop without doing any work.
- Open to new destinations (network, structured collector, etc.) without
  changing the logger or processors.

## The hard part

Decoupling **what gets logged** (level routing) from **where it gets
written** (destination). Most "quick" loggers tangle these together; that
tangling is what becomes painful at scale.

## Design

| Class | Role |
|---|---|
| `LogLevel` (enum) | DEBUG, INFO, WARNING, ERROR — with a severity int. |
| `Appender` (interface) + `ConsoleAppender`, `FileAppender` | Where lines go. **Strategy.** |
| `LogProcessor` (abstract) + `Debug/Info/Warning/ErrorProcessor` | The chain of handlers. **CoR.** |
| `Logger` | Facade: minimum-level filter + entry into the chain. |

<pre class="diagram">
   logger.info("user logged in")
         │
         ▼
   ┌─────────┐     not my level   ┌────────────┐    not my level   ┌────────────┐
   │  Debug  │ ──────────────────▶│   Info     │ ─── handled ─────▶│ Warning    │
   │processor│                    │ processor  │                   │ processor  │
   └────┬────┘                    └─────┬──────┘                   └────────────┘
        │ level == DEBUG?               │ level == INFO?
        ▼ yes                           ▼ yes
    Appender                        Appender
    (console)                       (console)
</pre>

A request travels down the chain until a link recognises it (or falls off).
Each link carries its own `Appender`, so different levels can route to
different destinations independently.

## Pattern: Chain of Responsibility + Strategy + Facade

Three patterns, on three different axes — and that's fine because each
solves a different problem:

- **CoR** decides "whose problem is this?" (level routing).
- **Strategy (Appender)** decides "how/where do I write?" (destination).
- **Facade (Logger)** gives callers a clean four-method surface (`debug`,
  `info`, `warn`, `error`) without exposing the chain.

```java
public abstract class LogProcessor {
    private final LogLevel level;
    private final Appender appender;
    private LogProcessor next;

    public void log(LogLevel requested, String message) {
        if (requested == level) {
            appender.append(requested, message);
        } else if (next != null) {
            next.log(requested, message);
        }
        // unhandled — silently dropped, fine for logging
    }
}
```

## Why exact-level match, not "≥ level"?

There are two CoR shapes for logging:

| Shape | Each handler logs if… | Effect |
|---|---|---|
| **Exact match** (this design) | `requested == this.level` | One destination per level. Crisp routing. |
| **Threshold** | `requested.severity >= this.level.severity` | Every handler ≥ threshold logs. Multiple destinations per call. |

The exact-match version reads cleaner in a teaching design and lets each
level have one home (e.g., ERROR → file). For multi-sink routing in
production you'd use the threshold variant — or attach a list of appenders
to each level and let it broadcast.

## Wiring the chain (the Facade)

```java
Appender console = new ConsoleAppender();
FileAppender errors = new FileAppender("errors.log");

LogProcessor chain = new DebugProcessor(console);
chain.setNext(new InfoProcessor(console))
     .setNext(new WarningProcessor(console))
     .setNext(new ErrorProcessor(errors));

Logger logger = new Logger(chain, LogLevel.INFO);   // threshold INFO
```

`Logger.log(level, msg)` filters out anything below the threshold before
handing to the chain. The threshold filter is the cheap fast path — most
debug noise is dropped without traversing the chain at all.

## A real-life observation

In production loggers (Log4j, SLF4J/Logback, java.util.logging) you'll see
the same shape: a hierarchical `Logger` (parent → child), level filters,
**appenders** that are interface-pluggable (console, rolling file, syslog,
Kafka). Naming the parts the same way as the repo design earns you
credibility on this one.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Exact-level CoR | Clean routing; small | Multi-sink needs a different shape |
| Appender Strategy | New sinks without code change to the logger | One interface |
| Threshold filter on the facade | Cheap fast path for noisy levels | Two filters to think about |

<div class="revision" markdown="1">

**Revision card — Logging Framework**

- **Chain of Responsibility** routes by level; **Strategy (Appender)** decides
  where each line goes; **Facade (Logger)** is the call site.
- Each link carries **its own appender**, so ERROR can go to a file while
  INFO goes to the console.
- **Threshold filter on the facade** drops noise before the chain runs.
- Production loggers (Log4j/Logback) follow the same shape — same vocabulary
  earns interview points.

</div>
