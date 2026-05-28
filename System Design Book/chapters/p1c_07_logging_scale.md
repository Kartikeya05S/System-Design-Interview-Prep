# Scaling the Logging Framework to a Centralized Log Pipeline

The LLD's CoR + appenders is what runs inside *one process*. The
distributed-systems version is the **ELK / Loki / Datadog** pipeline:
millions of log lines per second across thousands of services, indexed for
search, stored cheaply long-term.

## What changes

- **Producers** are many services; logs must aggregate centrally.
- **Throughput**: 1M+ log lines/sec.
- **Retention**: 30 days hot (searchable), 1 year cold (archival).
- **Searchable**: developers expect "find me errors with traceId=X in the
  last hour" in seconds.
- **Lossy on overload** is acceptable for INFO, not for ERROR.

## Back-of-envelope

| Quantity | Estimate |
|---|---|
| Log lines / sec | 1M peak |
| Avg line size | 500 B |
| Bandwidth | 500 MB/s ingress |
| Hot retention | 30 days |
| Hot storage | 500 MB/s × 30d ≈ **1.3 PB** |
| Cold storage | 5× hot (with compression and dedup) ≈ **5 PB** |

## High-level design

<pre class="diagram">
   service ──▶ local sidecar agent (e.g., Fluent Bit) ──┐
                                                          │
                                                          ▼
                                                  ┌───────────────┐
                                                  │ Kafka topics  │
                                                  │ per service / │
                                                  │ severity      │
                                                  └──────┬────────┘
                                                          │
                              ┌───────────────────────────┼─────────────┐
                              ▼                           ▼             ▼
                      ┌──────────────┐           ┌─────────────┐ ┌──────────┐
                      │ Index pipe   │           │ Cold store  │ │ Alerting │
                      │ → ES / Loki  │           │ (S3 parquet)│ │ pipeline │
                      └──────┬───────┘           └─────────────┘ └──────────┘
                              │
                              ▼
                      developers query
</pre>

## The interesting problems

### Lossy collection done right

You cannot back-pressure your service for the sake of logging — services
must not slow down because the log pipeline is congested. The pattern:

- **Local in-process queue** (bounded) — overflows DROP debug/info,
  PRESERVE warn/error.
- **Local sidecar** batches and forwards to Kafka. If Kafka is slow, the
  sidecar drops the lowest-priority messages first.
- **Kafka topic per severity**: separate partitions so an ERROR burst
  isn't queued behind a DEBUG flood.

This is the LLD's level-based routing, **expressed as topology** instead of
in-process chain links.

### Sampling

At 1M lines/sec, you don't want every line indexed. Standard practice:

- **Always index ERROR and WARN**.
- **Sample INFO/DEBUG at 1%** — keep enough to debug, drop most.
- **Trace-driven sampling**: when a trace is sampled (10% rate), keep *all*
  its lines, even debug. Lets you debug the slow request without keeping
  every line forever.

### Structured logging

Free-text log lines are an indexing nightmare. Every modern logger emits
JSON (or similar):

```json
{"ts": "2026-05-28T09:30:00Z", "lvl":"ERROR", "svc":"checkout",
 "trace_id":"abc123", "msg":"failed to capture payment", "err":"timeout"}
```

The index treats every field as searchable. The LLD's "render-at-send-time"
template idea generalizes: the **fields are the truth**, the message is one
field among many.

### Hot vs cold storage

| Tier | Where | What |
|---|---|---|
| **Hot (0–30 days)** | Elasticsearch / Loki indexes | Full-text searchable |
| **Cold (30d–1y)** | S3 with Parquet | Scanned with Presto / Athena when needed |
| **Archive (1y+)** | S3 Glacier | Compliance only |

A nightly job rolls over: yesterday's hot indexes are exported to Parquet
and dropped from ES.

## What the LLD taught that still matters

- **The Appender abstraction** is exactly what shows up at the sidecar level:
  pluggable destinations (Kafka, S3, local file).
- **Threshold filter** at the source is the cheap fast-path even at scale —
  if DEBUG is off, don't pay to drop them.
- **One destination per level** is too restrictive in production; modern
  setups fan out via the **topic-per-severity** pattern.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Lossy with priority preservation | Service stays fast | Some loss of low-priority data |
| Trace-driven sampling | Full traces of slow requests | More integration with tracing |
| Structured JSON logs | Trivially indexable | Slightly larger lines |
| Hot ES + cold Parquet | Recent fast, old cheap | Operational pipeline |

<div class="revision" markdown="1">

**Revision card — Logging at Scale**

- The LLD's **level routing + appender** scales to **topic-per-severity +
  pluggable sinks**.
- **Lossy-by-design** for low priority; preserve WARN/ERROR.
- **Sample with trace awareness** — when a request is sampled, keep all of
  its logs.
- **Structured JSON** is the format; fields drive search.
- **Hot ES + cold Parquet in S3** — same data, two-tier storage.

</div>
