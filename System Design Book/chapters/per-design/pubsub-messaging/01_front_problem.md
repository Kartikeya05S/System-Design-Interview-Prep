<div class="title-page">
<div class="title">Pub/Sub Messaging</div>
<div class="subtitle">A Complete System Design — LLD to Production HLD (Kafka-style)</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

A pub/sub messaging system is the **asynchronous primitive** every
other distributed system in this book leans on. Notification System
uses it. News Feed uses it. Ride Sharing uses it. Q&A Platform uses
it. Once you understand what's actually inside the box — partitions,
offsets, consumer groups, in-sync replicas — every other system in
your stack becomes easier to design.

This book takes one pub/sub broker from the in-process repo design
(a `ConcurrentHashMap` of topics with synchronous fan-out) to the
production architecture absorbing **millions of messages per second**
across a cluster of dozens of brokers — i.e., **Apache Kafka**.

We follow Kafka's design because it's the reference. The same
patterns appear in Apache Pulsar, AWS Kinesis, Google Pub/Sub, and
Redpanda. Differences are in the data plane and the operational
model; the **logical model is identical**.

Two ladders, as always:

- **The LLD ladder.** A `Topic` class, a `Subscriber` interface,
  thread-safe publish that fans out to all subscribers. Useful as
  a single-process broker (the repo's design).
- **The HLD ladder.** Topics partitioned across brokers, each
  partition an append-only log on disk, replicated for durability,
  consumed by groups of consumers tracking offsets. The repo's
  fan-out becomes a **partitioned, durable, replayable** log.

Alex Xu's 4-step framework for the HLD half; the 6-step LLD
playbook for the LLD half.

# Part I — The Problem

## Chapter 1 — What pub/sub is, and what makes it interesting

Pub/sub — "publish/subscribe" — is the messaging pattern where:

- **Publishers** send messages to a named **topic**.
- **Subscribers** receive every message published to a topic they're
  subscribed to.
- Publishers and subscribers don't know about each other; the broker
  is the middleman.

```text
   publisher A ─┐
   publisher B ─┼─▶ topic "orders" ─┬─▶ subscriber 1
   publisher C ─┘                    ├─▶ subscriber 2
                                     └─▶ subscriber 3
```

**Reading the diagram.** Three publishers all push messages onto the
single topic "orders." Three subscribers all receive every message —
**none of them lose a message; none of them see somebody else's
copy**. Decoupling: any publisher can join or leave; any subscriber
can join or leave; the broker carries on.

That's the surface. What makes it interesting at scale is **what
happens inside the topic**:

- How are messages **stored**? In memory? On disk?
- How are messages **ordered**? Globally? Per-publisher? Per-key?
- What happens if a **subscriber crashes** mid-consume?
- What happens if a **broker crashes** with un-replicated data?
- How do you scale to **millions of messages/sec**?
- How do you let a subscriber **replay** the last 7 days of messages
  without affecting other subscribers?

Every system in production has a pub/sub problem hiding inside it,
and the answers above are why pub/sub design is *the* interview
question for backend infrastructure roles.

### Why we use Kafka as the reference

Kafka is the de facto industry standard for high-throughput pub/sub.
Its design choices (partitioned append-only logs, consumer groups
with offset tracking, replication with in-sync replicas) became the
template that every newer system (Pulsar, Kinesis, Pub/Sub, Redpanda)
references. Even if you'll never run Kafka, **knowing how Kafka works
is knowing how modern pub/sub works**.

Pulsar separates the broker (stateless) from storage (BookKeeper).
Kinesis uses shards and 24-hour retention. Pub/Sub uses ack-based
durability without explicit topics. **All of them have the same five
concepts:** topic, partition, message, offset, consumer group. We
focus on Kafka.

## Chapter 2 — Clarifying requirements (Alex Xu, Step 1)

### Functional requirements

**Must-have**

- **Publish** a message to a named topic.
- **Subscribe** to a topic and receive every message at least once.
- **Consumer groups**: multiple consumer instances in one group
  *share* the work; multiple groups all see every message
  independently.
- **Durability**: messages survive broker restarts.
- **Retention**: messages live for a configurable time (e.g., 7 days)
  so consumers can catch up.
- **Replay**: a consumer can rewind to a previous offset.

**Should-have**

- **Ordering** per partition.
- **Key-based partitioning** (all messages for a key go to the same
  partition).
- **Throughput in the millions of messages/sec cluster-wide**.

**Nice-to-have / out of scope**

- Per-message TTL (Kafka has per-topic retention only).
- Strict global ordering across all partitions (inherently
  incompatible with partitioning).
- Built-in schema validation (real systems add a separate Schema
  Registry).

### Non-functional requirements

| Quality | Target |
|---|---|
| **Throughput** | 5M messages/sec cluster-wide; 100K msg/sec per partition |
| **Latency** | p99 < 50 ms producer → consumer |
| **Durability** | No loss after producer ack with `acks=all` |
| **Availability** | 99.95% on writes (one broker can fail without write impact) |
| **Replay window** | 7 days (configurable) |
| **Scale** | Tens of thousands of topics; thousands of partitions per topic |

The two dominant qualities:

> *"This is a high-throughput, durable, replayable log with
> per-partition ordering and at-least-once delivery."*

Memorize that sentence. Every design choice rounds back to one of
those phrases — **high-throughput, durable, replayable,
per-partition-order, at-least-once.**

### Assumptions

1. **Messages are byte arrays** (the broker doesn't care about
   format).
2. **Average message size is 1 KB.** Larger payloads (images,
   videos) go to object storage with the message containing the URL.
3. **Cluster is in one region.** Cross-region replication is a
   separate operational layer (MirrorMaker).
4. **Consumers are stateless from the broker's perspective** — they
   tell the broker where they are (their offset), and that's all the
   broker cares about.

### Out of scope (and why)

| Excluded | Why |
|---|---|
| Stream processing (filter, transform, aggregate) | A separate system (Flink, Kafka Streams) consumes from the broker |
| Per-message TTL | Kafka does retention by topic; this is the trade-off for throughput |
| Built-in schema | Schema Registry is a separate, well-known service |
| HTTP-friendly client | Kafka's TCP protocol is custom; HTTP REST proxies are separate add-ons |

## Chapter 3 — Back-of-envelope estimation

### The first number: total throughput

> 5,000,000 messages/sec across the cluster at peak.

Per-broker capacity:

```text
modern broker (24 cores, NVMe disks) ≈ 200,000 msg/sec write-side
                                       (with replication factor 3,
                                        each broker handles ~600K disk writes)
```

For 5M msg/sec write throughput → roughly **25 brokers**. Add capacity
for read fan-out (consumers reading), failure tolerance, and
headroom → **40 brokers in production**.

### The second number: storage

At 5M msg/sec × 1 KB avg × 7-day retention:

```text
ingress per second  = 5 GB/sec
ingress per day     = 5 GB/sec × 86,400 = 432 TB/day
storage for 7 days  = 3 PB

with replication factor 3:
total cluster storage = 9 PB
```

**9 PB.** Distributed across 40 brokers = ~225 TB per broker.

This is why Kafka brokers run on machines with **lots of disk** —
typically 12 × 16 TB HDDs or several NVMe drives, not cloud-managed
EBS volumes (which are too slow per byte).

### The third number: partitions

Per-partition throughput is bounded by a single broker's I/O for that
partition. ~100K msg/sec is a reasonable per-partition cap.

For 5M msg/sec, distributed evenly:

```text
total partitions = 5M / 100K = 50 partitions
```

That's the **minimum**. Real topics have many more partitions for
load distribution, future growth, and parallelism. A typical
high-volume topic in production has **100-500 partitions**.

### The fourth number: bandwidth

```text
network in  = 5 GB/sec
network out = 5 GB/sec × consumer fan-out (often 3-5 consumer groups)
            = 15-25 GB/sec out
```

**~25 GB/sec out** is the network constraint. Modern data-center
networks (25-100 Gbps per host) handle this, but it's why brokers
are often network-bound before they're disk-bound.

### What the numbers tell us

- **Disk I/O is the throughput driver**, not CPU.
- **9 PB is a lot of storage** but spread across 40 brokers it's
  manageable.
- **Network out > network in** because of consumer fan-out — the
  broker reads from disk and ships to multiple consumer groups.
- **Partitions are the unit of parallelism**, both for producers
  and consumers.

These four numbers shape every later decision.

## Chapter 4 — One sentence

> *"We're building a partitioned, replicated, append-only log for
> 5M msg/sec with 7-day retention, per-partition ordering, at-least-
> once delivery, consumer groups that share work, and offset-based
> replay — i.e., Apache Kafka."*

That sentence is the design.
