# Part IV — Operations

## Chapter 19 — Failure modes in detail

### 19.1 Broker crash mid-write

**Scenario.** Producer is mid-batch when broker B1 (leader of P0)
crashes. Producer gets a connection error.

**Detection.** Producer's broker connection drops; metadata refresh
shows P0's new leader is B2.

**Mitigation:**
1. Producer transparently retries the batch on B2 (the new leader).
2. With `acks=all` and `enable.idempotence=true`, retries are
   deduplicated by Kafka — no double-write.
3. The cluster auto-reassigns P0's followers.

**Worst case.** Few ms of producer-perceived latency on the failover.

### 19.2 Slow consumer

**Scenario.** A consumer in the "analytics" group is stuck (network,
GC, database backpressure). Its lag grows; it falls behind the
producers.

**Detection.** Per-consumer-group lag metric. Alert when lag
exceeds 1 minute of messages.

**Mitigation:**
1. Operator scales up the analytics consumer group (more consumers).
2. The new consumers join the group; rebalance assigns them
   partitions; lag drops.
3. If the consumer is permanently broken, move offset forward
   (skipping unprocessed messages, accepting data loss for this
   group only).

Other consumer groups are unaffected. **This is one of the killer
features** of Kafka: a slow consumer in one group cannot break
the other groups.

### 19.3 Poison message

**Scenario.** A specific message in a partition causes consumers to
crash. They retry forever, blocking the partition.

**Detection.** Consumer crashes or restarts repeatedly; alert.

**Mitigation:**
1. Consumer code catches deserialization / processing errors.
2. Send the bad message to a **dead-letter topic** with diagnostic
   metadata.
3. Commit the offset and continue.

Without this, one bad message stalls the entire group. **Dead-
letter handling is mandatory** in production consumers.

### 19.4 ISR shrinks below minimum

**Scenario.** Two brokers in a 3-replica setup are down or slow.
`min.insync.replicas=2` is the policy.

**Detection.** Producers see `NotEnoughReplicasException` on `acks=all`.

**Mitigation:**
1. Producers fail (returning the error to the calling service).
2. The calling service queues or fails the operation.
3. Operations are paged; restore the missing brokers.
4. When ISR returns to 2+, writes resume.

**Worst case.** Affected partitions reject writes temporarily.
Better than silently accepting writes that might be lost.

## Chapter 20 — Monitoring

### 20.1 Golden signals (per-broker)

| Signal | Threshold |
|---|---|
| CPU | < 60% |
| Disk I/O wait | < 5% |
| Network out | < 70% of NIC |
| Per-partition produce rate | within historical norms |
| Replication lag (followers behind leader) | < 1000 messages or < 30 s |

### 20.2 Per-topic metrics

| Metric | Why |
|---|---|
| Messages/sec in | Volume tracking |
| Bytes/sec in | Bandwidth planning |
| Partition imbalance | Hot partitions |
| Under-replicated partitions | A follower is behind |
| Offline partitions | A partition has no leader (alerts!) |

### 20.3 Per-consumer-group metrics

| Metric | Why |
|---|---|
| Consumer lag (per partition, per group) | The critical metric |
| Commits/sec | Health of the consumer |
| Rebalance rate | Frequent rebalances → fix consumer config |

**Consumer lag is *the* metric.** If lag is growing for a consumer
group, that group can't keep up; investigate.

## Chapter 21 — Capacity planning

### 21.1 What scales with what

| Component | Driver | When to scale |
|---|---|---|
| Number of brokers | Total disk + bandwidth | Per-broker CPU > 60% sustained |
| Per-topic partitions | Per-partition throughput limits | One partition serving > 100K msg/sec |
| Replication factor | Durability requirements | Almost never adjust after launch |
| Retention | Storage available × consumers' replay window | Storage > 70% |

### 21.2 Cost

40 brokers, each with 12 × 16 TB disks (cloud) ≈ $5K/month per
broker → **~$200K/month** in compute + storage. Plus network egress.

At 5M msg/sec, that's roughly **$0.001 per million messages** —
extremely cheap for the durability and replay guarantees.

## Chapter 22 — Migration story

### 22.1 Adding a new partition count

Adding partitions to an existing topic is **operationally messy**:
- Existing keys redistribute. A key `K` that mapped to partition 3
  in a 4-partition topic might map to partition 7 in an 8-partition
  topic.
- **Per-key ordering is broken** across the change.

The standard approach:
1. Create a new topic with the desired partition count.
2. **Mirror** old topic → new topic via a custom consumer.
3. Migrate producers and consumers to the new topic.
4. Delete the old.

Disruptive; plan partition count carefully at creation.

### 22.2 Migrating from RabbitMQ / SQS to Kafka

Phase 1: **Dual-write.** Producers write to both old and new.
Phase 2: **Backfill** (if needed). Replay historical messages from
old to new via a one-shot job.
Phase 3: **Cut over consumers.** Move them to the new system one
group at a time.
Phase 4: **Decommission** the old.

Same pattern as any messaging migration. Plan for weeks, not days.

# Part V — Comparison and Revision

## Chapter 23 — How real systems compare

### 23.1 Apache Pulsar

- Separates **broker** (stateless) from **storage**
  (Apache BookKeeper).
- Topics are organized into **tenants** and **namespaces**.
- Supports per-message TTL (unlike Kafka).
- Slightly higher latency than Kafka, but more flexible.

The logical model is the same as Kafka — partitions, offsets,
consumer groups. The difference is operational: Pulsar's broker
can be scaled independently of storage.

### 23.2 AWS Kinesis

- "Shards" instead of partitions; 24-hour to 365-day retention.
- Pay per shard-hour and per million records.
- Limited per-shard throughput (1 MB/sec write, 2 MB/sec read).
- Fully managed; no broker operations.

Higher cost; lower operational burden. The choice between Kinesis
and Kafka is almost always **operational expertise vs. dollars**.

### 23.3 Google Cloud Pub/Sub

- No explicit partitions; auto-scales.
- Per-message ack model (closer to SQS than Kafka).
- Up to 7-day retention.
- Best for **at-least-once with simple semantics**; not for
  high-throughput stream processing.

### 23.4 Redpanda

- Kafka API-compatible, but rewritten in C++ on a single-threaded
  per-core architecture (Seastar framework).
- Eliminates the JVM and ZooKeeper.
- Higher throughput and lower latency than Kafka on equivalent
  hardware.

A drop-in replacement for Kafka when you want better performance
and don't need Kafka's enormous ecosystem.

### 23.5 What the patterns reveal

Across all four:
- **Partition (or shard) is the unit of parallelism.**
- **Append-only log is the storage model.**
- **Replication for durability** (sometimes hidden, as in Kinesis).
- **At-least-once with idempotency** is the default.

Kafka's design choices have **defined the space**.

## Chapter 24 — Interview cheat sheet

A 45-minute answer:

### Minutes 0–5: clarify
- "Functional: publish, subscribe, durability, retention, replay."
- "Non-functional: high-throughput, at-least-once, per-partition
  order."
- "Scale: 5M msg/sec, 7-day retention, 9 PB total storage."

### Minutes 5–10: back-of-envelope
- "9 PB total → ~40 brokers."
- "Partition unit of parallelism — 100-500 per topic at scale."

### Minutes 10–25: high-level design
- Draw: topic → N partitions → log files; producers route by
  `hash(key) % N`; consumers read by offset.
- Replication factor 3 with ISR.
- Consumer groups share partitions; offsets stored in
  `__consumer_offsets`.

### Minutes 25–40: deep dives
- **Storage:** sequential append, page cache, zero-copy via
  `sendfile`.
- **Replication:** ISR, `acks=all`, leader election from ISR only.
- **Hot partitions:** salt the key; over-partition.
- **Metadata:** small Raft quorum (KRaft); data plane never
  touches it.

### Minutes 40–45: wrap up
- 10× scale → more brokers; 100× → broker/storage separation.
- Failure modes: broker crash → ISR failover; slow consumer →
  group isolated; poison message → DLQ.
- Out of scope: per-message TTL, strict global ordering.

### What earns "great" vs "good"
- **Naming sequential writes + page cache + zero-copy** as the
  performance trio.
- **ISR semantics** in detail (acks, election rules).
- **Per-key partitioning** for ordering.
- **`__consumer_offsets`** as a regular Kafka topic.
- **Hot partition mitigation** before being asked.

## Chapter 25 — Revision card

<div class="revision" markdown="1">

**Revision card — Pub/Sub Messaging (Kafka-style)**

**Three numbers**
- 5M msg/sec cluster; 100K msg/sec per partition; 100-500
  partitions per high-volume topic.
- 9 PB total storage (with replication factor 3); ~40 brokers.
- 7-day retention; offsets per (group, partition) in
  `__consumer_offsets`.

**LLD (in-process)**
- 3 classes: `PubSubService`, `Topic`, `Subscriber`.
- **Observer pattern.**
- `CopyOnWriteArrayList` for subscribers (lock-free reads).
- Async delivery via thread pool (with backpressure).

**HLD (distributed)**
- **Topic = partitions of an append-only log on disk.**
- Producer: `hash(key) % numPartitions` (or round-robin).
- Order **per-partition**, not global.
- Replication factor 3; ISR; `acks=all` +
  `min.insync.replicas=2` = no loss after ack.
- **Leader election from ISR only** — never from out-of-sync.
- Consumer groups share partitions; **offsets stored in
  `__consumer_offsets`** (a regular Kafka topic).
- **At-least-once** by default; consumer is idempotent.
- **Sequential disk + page cache + zero-copy (`sendfile`)** = fast.
- **Cluster metadata** in a small Raft quorum (KRaft / ZK); data
  plane never touches it.

**Hot partition mitigation**
- Salt the key.
- Over-partition.
- Custom partitioner for known-hot keys.

**Failure modes**
- Broker crash → ISR follower promoted; producers retry idempotently.
- Slow consumer → that group lags; other groups unaffected.
- Poison message → DLQ.
- ISR < min → writes refused (better than silent loss).

**Trade-off summary**
1. Partitioned log → linear scale, no global order.
2. RF=3 + acks=all → durable, slower writes.
3. ISR-only election → no silent data loss.
4. Sequential disk + page cache + zero-copy → throughput.
5. Long retention → replayable, more storage.

</div>

## Chapter 26 — Elevator pitch

> *"A topic is partitioned across brokers; each partition is an
> append-only log on disk with N replicas. Producers route by
> `hash(key) % partitions` for per-key ordering. Consumers in a
> group share partitions (one consumer per partition); offsets
> are stored in a Kafka topic itself. With `acks=all` and
> in-sync replicas, no message is lost after acknowledgement.
> Sequential disk writes, page cache, and zero-copy reads make
> commodity hardware fast. Cluster metadata lives in a small
> Raft quorum; the data plane never touches it."*

Recite that — the design is covered.
