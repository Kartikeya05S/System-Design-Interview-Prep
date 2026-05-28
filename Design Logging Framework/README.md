# Logging Framework

A small logger that routes messages by level to different destinations.

## The interview points
- **Chain of Responsibility**: one `LogProcessor` per level, linked together.
  A message travels down the chain until the matching link handles it. The
  caller just hands the message to the head — it doesn't know which link acts.
- **Strategy for output (`Appender`)**: *where* a line goes (console, file, …)
  is separate from *whether* it should be logged. Each processor carries its own
  appender, so you can route `ERROR` to a file while everything else goes to the
  console — without changing any processor code.
- **Facade (`Logger`)**: callers use `logger.info(...)`, never the chain. A
  minimum-level threshold drops low-severity messages up front.

## Why this split is the "right" answer
"Whether to log" (level/threshold) and "where to log" (destination) are two
independent axes. Chain of Responsibility handles the first; the Appender
strategy handles the second. Adding a new level = one processor class; adding a
new destination = one appender class.

## Files
| File | Role |
|---|---|
| `LogLevel` | DEBUG < INFO < WARNING < ERROR |
| `Appender` + `ConsoleAppender`/`FileAppender` | output destinations |
| `LogProcessor` (abstract) + `Debug/Info/Warning/ErrorProcessor` | the chain |
| `Logger` | facade + threshold filter |

## Run
```bash
javac *.java && java LoggingDemo
```
DEBUG is filtered (threshold INFO); ERROR lines land in the file appender, the
rest on the console.
