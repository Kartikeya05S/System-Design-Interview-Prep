# Pub/Sub Messaging Queue (Kafka-style)

The repo's `PubSubService` is a single-process broker: publishers post messages
to topics; subscribers receive them. That model — pub/sub — is the most useful
asynchronous primitive in distributed systems. This chapter scales it to a
distributed log: partitioned, durable, replicated, replayable. The reference
design here is what Kafka actually does; the surface is small but the implications
ripple through every other system we build.

## Step 1 — Scope and back-of-envelope

### Functional requirements

- **Producers** publish messages to a named **topic**.
- **Consumers** subscribe to a topic and receive every message **at least once**.
- **Consumer groups**: multiple consumers in one group share the work (each
  message goes to exactly one group member); multiple groups all see every
  message independently.
- Messages are **durable** for a retention period (e.g. 7 days).
- Consumers can **replay** from any prior point.

### Non-functional

- **Throughput** in the millions of messages per second cluster-wide.
- **Ordering within a partition**, but not globally.
- **Durability**: no messages lost after the producer's `ack`.
- **Horizontal scaling**: add brokers, add throughput.

### Back-of-envelope

| Quantity | Estimate |
|---|---|
| Topics | 10K |
| Producers | 100K |
| Consumers | 200K |
| Messages /sec (cluster) | **5M peak** |
| Avg message size | 1 KB |
| Bandwidth /sec | **~5 GB/s** ingress + ~10 GB/s egress (each msg read ~2×) |
| Retention | 7 days |
| Total storage | 5M × 1 KB × 86,400 × 7 ≈ **3 PB** |

That number explains a lot about how Kafka is built. **3 PB of write-once,
append-only data** is what dictates the design — and why we'll lean on sequential
disk I/O.

## Step 2 — High-level design

<pre class="diagram">
                                topic = orders, partitions = 4
   ┌────────────┐    publish    ┌──────────────────────────────┐
   │ Producer 1 │──────────────▶│  Broker cluster (e.g. 12)    │
   │ Producer 2 │               │  ┌────────┐  ┌────────┐      │
   │   ...      │               │  │ P0     │  │ P2     │      │
   └────────────┘               │  │ leader │  │ leader │      │
                                │  └────────┘  └────────┘      │
                                │  replicas: P0', P0'' ...     │
                                └──────────┬───────────────────┘
                                           │ pull (offset-based)
                                           ▼
                                ┌──────────────────────────────┐
                                │ Consumer group A (orders-svc)│
                                │   c1 -> P0,P1                │
                                │   c2 -> P2,P3                │
                                ├──────────────────────────────┤
                                │ Consumer group B (analytics) │
                                │   each consumer reads its own│
                                └──────────────────────────────┘
</pre>

### Core concepts

| Term | Meaning |
|---|---|
| **Topic** | Logical channel ("orders", "clicks") |
| **Partition** | Append-only log; ordered within itself |
| **Offset** | Monotonic position of a message in a partition |
| **Broker** | Server that hosts partitions |
| **Replica** | Copy of a partition on another broker (durability) |
| **Leader** | The replica that handles all reads/writes for a partition |
| **Consumer group** | Set of consumers cooperatively reading a topic |

### API contract

```text
produce(topic, key?, value, headers?)
    -> offset, partition, ack

subscribe(topic, group)
    -> stream of (partition, offset, key, value)
commit(group, partition, offset)   // checkpoint progress

seek(group, partition, offset)     // for replay
```

`key?` matters: a partitioner uses `hash(key) % numPartitions` to choose the
partition, which is how we get **ordering within a key** (all of a user's
events land in one partition).

## Step 3 — Deep dive

### 3a — The partitioned log (and why disks are not slow)

Each partition is a sequence of segment files on disk:

```text
/var/kafka/orders-0/
  00000000000000000000.log     (first segment, 1 GB)
  00000000000004523103.log     (next segment)
  00000000000004523103.index   (offset -> file position)
```

Producers append to the active segment; consumers read from any offset.
**Sequential disk writes are 100× faster than random ones** — easily 600 MB/s
per spinning disk, multi-GB/s on NVMe. By making the workload append-only and
read-mostly-sequential, the broker turns a "slow" disk into a high-throughput
device.

Two operational details follow:

- **Page cache** does the read caching for free. The broker doesn't manage a
  cache; the OS does.
- **Zero-copy reads** (`sendfile`) skip user-space copies — the kernel sends
  bytes directly from the page cache to the consumer's socket.

### 3b — Replication for durability

Each partition has *N* replicas (typically 3): one leader and N-1 followers.

```text
P0 leader:   broker B1   <─── producers, consumers
P0 follower: broker B2   ──┐
P0 follower: broker B3   ──┴── pull from leader, persist locally
```

**The In-Sync Replica (ISR) set** is the followers that are caught up. A producer
configures `acks`:

| `acks` setting | Producer waits for | Trade-off |
|---|---|---|
| `0` | Nothing (fire-and-forget) | Highest throughput; can lose data |
| `1` | Leader has written | Default; loses data if leader crashes before replication |
| `all` (or `-1`) | All ISR have written | Slowest; durable as long as one ISR survives |

For "no message loss after ack", use `acks=all` and `min.insync.replicas=2`
on a replication factor of 3.

**Leader failover**: a follower in ISR is promoted. Followers not in ISR
(i.e., lagging) are *not* eligible — promoting them would silently drop
unreplicated messages.

### 3c — Consumer groups and offset tracking

A consumer group is a set of consumers that **share the partitions** of a
topic. The broker assigns partitions to consumers; on a member join/leave
the assignment **rebalances**.

Each (group, partition) has a **committed offset** — the last position the
group has processed. Stored… in another Kafka topic (`__consumer_offsets`).
Consumers commit periodically (every few seconds) or after each batch.

Two delivery semantics fall out:

- **At-least-once.** Commit *after* processing. A crash before commit means
  redelivery → duplicates → consumer must be idempotent.
- **At-most-once.** Commit *before* processing. A crash after commit means
  skip → message lost. Rarely the right choice.

True "exactly-once" needs **transactional producers** (idempotent writes
tagged with a producer id and sequence number) plus a **transactional
consumer-then-produce pipeline** (commit the offset and the next message
atomically). Costly but real.

### 3d — Hot partitions and the "single key" problem

If 90% of your messages share one key, they all land on one partition. That
partition's broker is hot; everyone else idles. Two mitigations:

- **Composite key** — extend the key with a small random salt
  (`key||rand(0..9)`). Trades strict per-key ordering for load balance.
- **Manual partitioner** — for the small set of hot keys, hash to multiple
  partitions and reconcile downstream.

A good interview answer names hot partitions as a *known weakness of any
hash-partitioned system* before being asked.

### 3e — Producer write path in detail

```text
producer.send(record) {
   1. choose partition (key hash or round-robin)
   2. batch in memory (linger.ms / batch.size)
   3. ship to partition leader
   4. leader appends, replicates to ISR, fsyncs (optional)
   5. ack returns
}
```

**Batching is the most important throughput knob.** Producer `linger.ms=10ms`
collects more messages into one network call; compression makes that even
better. The brokers are batchier than they look — much of Kafka's throughput
comes from amortizing fixed costs across batches.

### 3f — Consumer read path

```text
consumer.poll() {
   1. for each assigned partition, send fetch(offset, max_bytes)
   2. broker reads from page cache via sendfile
   3. consumer deserializes, processes, commits
}
```

Fetches are **long-poll** — the broker holds the request open until either
new data arrives or a timeout. Avoids busy-waiting; minimizes latency.

### 3g — Cluster metadata: the coordinator problem

Where does the cluster *agree* on which broker is leader for which partition?
Two answers in Kafka's history:

- **ZooKeeper** (legacy): a separate quorum system.
- **KRaft** (current): a Raft consensus among a small subset of brokers,
  internal to the cluster.

The principle either way: **a small Raft / Paxos quorum is the brain**; the
rest of the cluster is the muscle. Metadata operations (create topic, leader
election) go through the quorum; data ops never do.

### 3h — Schema and compatibility

Producers and consumers evolve at different speeds. A **schema registry** is
the standard answer: each message references a schema id; producers register
new schemas (additive only — backward-compatible); consumers fetch by id.
This is the boring infrastructure that prevents 3 a.m. outages.

## Step 4 — Wrap up

### Bottleneck at 10× scale

10× → 50M msg/s, ~50 GB/s ingress. You need a *larger* cluster (hundreds of
brokers) and to think hard about:

- **Tiered storage**: hot recent segments on local NVMe, older segments
  flushed to object storage (S3) and fetched on demand.
- **Cross-cluster replication** (MirrorMaker / Confluent Replicator) for
  disaster recovery.

### Failure modes

| Failure | Mitigation |
|---|---|
| Broker crash | Followers in ISR are promoted; clients refresh metadata |
| Slow consumer | Producer back-pressures (queue fills); consumer falls behind on offsets; alerting on lag |
| Network partition | Min-ISR refuses writes if too few replicas are reachable |
| Disk failure | Replica is rebuilt from peers; rate-limit recovery to not starve traffic |
| Poison message (parses wrong) | Skip + dead-letter; consumer must not block the partition |

### What's out of scope

- **Per-message TTL.** Kafka does retention by time/size per topic, not per
  message. Use a queue (SQS/RabbitMQ) if you need per-message TTL.
- **Strict global ordering across keys.** Inherent to partitioning.
- **Tiny payloads at sub-ms p99.** Kafka is throughput-optimized; for
  microsecond latency, look at NATS / Redis Streams.

### Trade-off summary

| Choice | Take | Pay |
|---|---|---|
| Partitioned log | Massive horizontal scale | No global ordering |
| Replication factor 3 | Durable against single failures | 3× storage |
| `acks=all` | No loss after ack | Latency + lower throughput |
| Batching + zero-copy | High throughput on commodity disks | Slight per-message latency (10ms linger) |
| Long retention | Replayable consumers | Storage cost |

<div class="revision" markdown="1">

**Revision card — Pub/Sub (Kafka-style)**

- **Topic = partitions of an append-only log.** Order is per-partition.
- **Key → partition** via hash; ordering is per-key.
- **Replication factor 3 + `acks=all` + `min.insync.replicas=2`** for
  durability without losing too much availability.
- **Consumer groups** share partitions; **offsets** are committed per
  (group, partition) and themselves stored in a topic.
- **At-least-once** is the default; consumer is idempotent.
- **Sequential disk + page cache + zero-copy** is why a "boring" log is fast.
- **A tiny Raft/ZK quorum manages metadata**; data plane never touches it.

</div>
