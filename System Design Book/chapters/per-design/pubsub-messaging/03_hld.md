# Part III — High-Level Design

The LLD's `Topic` was an in-memory list. Production Kafka's
"topic" is **a partitioned, replicated, append-only log on disk**.
This Part walks the design.

Alex Xu's four steps.

## Chapter 11 — Step 1 recap

From Part I:
- 5M msg/sec cluster-wide.
- 9 PB total storage (with replication factor 3).
- ~40 brokers, partitions in the 100-500 range per high-volume topic.

Dominant qualities: **high-throughput, durable, replayable,
per-partition-order, at-least-once**.

## Chapter 12 — Step 2: propose the design

### 12.1 The architecture

<pre class="diagram">
                  topic "orders" — 4 partitions
   ┌──────────┐
   │ Producer │───┐
   │ 1        │   │
   └──────────┘   │
                  │ message goes to partition = hash(key) mod 4
   ┌──────────┐   │       (or round-robin if no key)
   │ Producer │───┤
   │ 2        │   │
   └──────────┘   │
                  ▼
   ┌──────────────────────────────────────────────────────┐
   │ Broker cluster (12 brokers in this picture)          │
   │                                                       │
   │  ┌──────────┐  ┌──────────┐  ┌──────────┐  ┌──────────┐
   │  │ P0       │  │ P1       │  │ P2       │  │ P3       │
   │  │ leader   │  │ leader   │  │ leader   │  │ leader   │
   │  │ (B1)     │  │ (B4)     │  │ (B7)     │  │ (B10)    │
   │  └──────────┘  └──────────┘  └──────────┘  └──────────┘
   │  replicas: P0' on B2,B3;  P1' on B5,B6;  ...           │
   └─────────────────────────┬────────────────────────────┘
                              │ consumer fetches by offset
              ┌───────────────┼───────────────┐
              ▼               ▼               ▼
   ┌─────────────────┐ ┌─────────────────┐ ┌─────────────────┐
   │ Consumer group  │ │ Consumer group  │ │ Consumer group  │
   │ "orders-svc"    │ │ "analytics"     │ │ "fraud-detector"│
   │ c1 → P0, P1     │ │ c1 → P0,P1,P2,P3│ │ c1 → P0,P1      │
   │ c2 → P2, P3     │ │  (one consumer  │ │ c2 → P2,P3      │
   │ (workshare 1:1) │ │   reads all)    │ │                 │
   └─────────────────┘ └─────────────────┘ └─────────────────┘
</pre>

**Reading the diagram, top to bottom.** Five things to notice:

1. **A topic is divided into partitions.** Each partition is an
   independent log. The number of partitions is set at topic
   creation (changing it later is operationally painful).
2. **Each partition has a leader on one broker.** Producers and
   consumers talk to the leader. Replicas on other brokers shadow
   the leader's log for durability.
3. **Producers pick the partition.** If they supply a `key`, the
   partitioner uses `hash(key) % numPartitions`. Otherwise
   round-robin. **Same key → same partition → ordered for that
   key.**
4. **Consumer groups share the work.** Within a group, each
   partition is assigned to exactly one consumer. Multiple groups
   independently read the same partitions at their own offset.
5. **Offsets are per (consumer-group, partition).** "orders-svc"
   might be at offset 12345; "analytics" at 12300; "fraud-
   detector" at 12500. The broker stores none of this on its
   own — consumer groups commit their offsets, themselves, to a
   special internal topic.

This single diagram captures Kafka's logical model. Everything else
is implementation detail.

### 12.2 The core concepts

| Term | Meaning |
|---|---|
| **Broker** | One server in the cluster |
| **Topic** | Logical channel (e.g., "orders") |
| **Partition** | An append-only log within a topic |
| **Offset** | Monotonic position within a partition |
| **Replica** | Copy of a partition on another broker |
| **Leader** | The replica that handles all writes/reads for a partition |
| **Follower** | A replica that pulls from the leader |
| **ISR (in-sync replicas)** | Followers caught up to within a threshold |
| **Producer** | A client that publishes |
| **Consumer** | A client that subscribes |
| **Consumer group** | A set of consumers cooperatively reading a topic |

### 12.3 API contract (key operations)

**Producer:**
```text
producer.send(topic, key=null, value, headers={}) → Future<Metadata>
   // returns offset, partition, timestamp once the broker acks
producer.flush()
producer.close()
```

**Consumer:**
```text
consumer.subscribe([topic1, topic2])
records = consumer.poll(timeout)        // long-poll fetch
for r in records: process(r)
consumer.commit(offsets)                 // checkpoint progress
consumer.seek(partition, offset)         // for replay
```

**Admin:**
```text
admin.createTopic(name, partitions, replicationFactor)
admin.deleteTopic(name)
admin.describeTopic(name) → topic metadata
```

## Chapter 13 — Step 3: Deep dive — the partitioned log

### 13.1 Why partitions

A single log per topic doesn't scale: only one broker can write at a
time (writes to a single file are inherently serialized). Partitions
**parallelize**:

- N partitions → N brokers can serve writes simultaneously.
- N partitions → N consumers in a group can read simultaneously.

The trade-off: **order is per-partition, not per-topic**. A topic
with 4 partitions has 4 independent ordered logs. Cross-partition
order is undefined.

### 13.2 The on-disk layout

A partition is a sequence of **segment files** on disk:

```text
/var/kafka/orders-0/                   ← partition 0 of "orders"
    00000000000000000000.log           ← first segment (e.g., 1 GB)
    00000000000004523103.log           ← next segment, starts at offset 4523103
    00000000000009046205.log           ← and so on
    00000000000004523103.index         ← (offset → file position) sparse index
    00000000000004523103.timeindex     ← (timestamp → offset) sparse index
```

**Producers append** to the last (active) segment file. When it
reaches the segment size limit, it's "rolled" — closed for writes,
opened for reads only — and a new segment file is created.

**Consumers** seek to an offset via the index, then read sequentially.

### 13.3 Why this is fast

Three properties make Kafka fast despite using ordinary disks:

1. **Sequential writes.** Appending to the end of a file is what
   spinning disks (and even NVMe) are best at. 600 MB/s+ sequential
   write speed is normal.
2. **Page cache, not application cache.** Kafka doesn't manage a
   cache of recent messages; the OS does (the filesystem cache).
   Reads of recent messages hit RAM with zero application code.
3. **Zero-copy reads.** `sendfile(2)` ships bytes from the file
   directly to the consumer's socket, skipping userland copies.
   Throughput is bounded by network speed, not CPU.

These three together — **sequential disk + page cache + zero-copy** —
are why Kafka can sustain GB/sec per broker on commodity disks.

### 13.4 Retention

Each topic has a retention policy. Either time-based
(`retention.ms = 604800000` = 7 days) or size-based
(`retention.bytes = 100 GB`). Segments older than the limit are
deleted.

**Retention is per topic, not per message.** Kafka cannot expire a
single message early. (Compacted topics are a separate beast for
key-keyed state.)

## Chapter 14 — Step 3: Deep dive — replication

### 14.1 The ISR model

Each partition has N replicas (typically 3): one leader, N-1
followers. The followers pull from the leader.

<pre class="diagram">
   P0 leader (broker B1)   ←—— producers, consumers
        │
        │ followers pull (and ack)
        ▼
   P0 follower (B2)  P0 follower (B3)
   ↑ in ISR          ↑ in ISR (caught up)

   ISR = {B1, B2, B3} initially
   If B3 falls > 30s behind:
       ISR = {B1, B2}    ← B3 is "out of sync"
   B3 catches up:
       ISR = {B1, B2, B3}
</pre>

**Reading the diagram.** Three replicas, one (B1) is leader. The
leader serves writes/reads; followers pull asynchronously. The
**ISR (in-sync replica) set** is the followers caught up to within
some lag threshold (default 30 seconds or 4000 messages).

A follower that falls behind drops out of the ISR. When it catches
up, it rejoins. The ISR set determines two important things:

1. **Producer ack semantics** (next section).
2. **Who's eligible for leader election** if the leader fails.

### 14.2 Producer `acks` setting

A producer's `acks` setting controls the durability/latency
trade-off:

| `acks` | Producer waits for | Trade-off |
|---|---|---|
| `0` | Nothing | Highest throughput; might lose data if broker crashes |
| `1` | Leader to have written (locally) | Default; lose data if leader crashes before replicating |
| `all` or `-1` | Every ISR member to have written | Slowest; durable as long as one ISR survives |

For "no message loss after ack," use `acks=all` **and**
`min.insync.replicas=2` (the broker refuses writes if the ISR
shrinks below 2). With replication factor 3, this tolerates one
broker loss.

### 14.3 Leader failover

When a broker (and its leaders) crash, Kafka picks a new leader
from the ISR. The promoted follower had every committed message,
so no data loss.

**Critical detail:** Kafka only elects from the ISR — never from
a follower outside the ISR. Promoting an out-of-sync replica would
**silently lose** the messages between the new leader's last ack
and the failed leader's last write. ISR-only election is
non-negotiable.

There's a config (`unclean.leader.election.enable`) to allow
non-ISR election. Default is `false`. Turning it on means choosing
availability over durability — sometimes worth it for non-critical
data, but you should explicitly understand the trade-off.

## Chapter 15 — Step 3: Deep dive — consumer groups

### 15.1 The work-sharing model

A consumer group's job: **share the topic's partitions** among
its members.

- Consumer group of 1 → that one consumer reads all partitions.
- Consumer group of N (N ≤ partitions) → each consumer is assigned
  ~partitions/N partitions.
- Consumer group of N > partitions → some consumers are idle (one
  partition per consumer at most).

**Each partition is assigned to exactly one consumer in the group.**
This is what makes work-sharing safe — no two consumers in the same
group process the same message.

### 15.2 Offset commits

Each consumer commits its offset for each partition periodically
(every few seconds) or after each batch. The offset says "I've
processed everything up to here."

Where are offsets stored? **In Kafka itself**, in an internal topic
called `__consumer_offsets`. This is one of Kafka's design choices:
metadata about consumers lives in a partition just like everything
else. Replicated, durable, recoverable.

### 15.3 The two delivery semantics

| Semantic | How | Trade-off |
|---|---|---|
| **At-least-once** | Commit *after* processing | Crash before commit → redelivery → duplicates. Consumer must be idempotent. |
| **At-most-once** | Commit *before* processing | Crash after commit → message lost. Rarely desired. |

**At-least-once is the default.** The consumer must be idempotent
(processing the same message twice is safe). The dedup pattern from
the Notification System chapter (per-event-id check in Redis) is
the standard idempotent pattern.

For true **exactly-once**, you need:

1. **Idempotent producer** (Kafka has this — `enable.idempotence=true`).
2. **Transactional producer-consumer pipeline** (consume → produce →
   commit offset atomically).
3. **Application-level idempotency** on side effects (database
   writes, external API calls).

Kafka Streams and Flink handle (1) and (2) for you; (3) is your
problem.

### 15.4 Rebalancing

When a consumer joins or leaves a group, partition assignments are
**rebalanced**. Kafka's rebalance protocol:

1. The group coordinator (a broker) notices the member change.
2. Existing consumers pause processing.
3. The coordinator reassigns partitions to the new set of consumers.
4. Consumers resume processing on their new assignments.

**Rebalances are disruptive** — processing pauses, often for
hundreds of ms. The newer "incremental cooperative rebalancing"
reduces this, but rebalances should still be infrequent in
healthy operation.

## Chapter 16 — Step 3: Deep dive — hot partitions

If 90% of messages have the same key, they all land on the same
partition. That partition's broker is hot; everyone else idles.

### 16.1 Detection

Per-partition metrics: messages/sec, bytes/sec, broker CPU. A
partition serving 80% of a topic's traffic is a hot partition.

### 16.2 Mitigation

**Salt the key.**
```text
key = userId || "_" || random(0..9)
```
Trades strict per-userId ordering for 10× spread across partitions.
The downside: ordering is now per-(userId, salt), not per-userId.
Acceptable for most workloads.

**Custom partitioner.** For known hot keys, hash to multiple
partitions and have consumers merge on read. More complex.

**More partitions.** If the workload is broadly uniform but you've
under-partitioned, just create the topic with more partitions next
time. (You can't add partitions to an existing topic without
disrupting per-key ordering.)

## Chapter 17 — Step 3: Deep dive — cluster metadata

Kafka brokers need to agree on:
- which broker is leader for which partition,
- which brokers are in the ISR for which partition,
- topic configurations,
- consumer group metadata.

This is **a small amount of strongly-consistent state**, accessed
by every broker.

### 17.1 ZooKeeper (legacy)

For most of Kafka's history, a separate ZooKeeper cluster (a Paxos-
inspired consensus system) held this metadata. Brokers would
write to ZooKeeper for any metadata change; consumers would read
from it.

### 17.2 KRaft (current)

Modern Kafka (3.0+) replaces ZooKeeper with **KRaft** — a Raft
consensus among a small subset of brokers, internal to the cluster.
One less dependency to operate.

### 17.3 The architectural principle

Either way, the design principle is: **a small Raft / Paxos
quorum is the brain; the rest of the cluster is the muscle**.

Data path (produce, consume) never touches the quorum. Only
metadata operations (create topic, leader election, ISR update)
go through it. This is the same pattern HDFS, Cassandra,
Elasticsearch, and almost every other distributed storage system
uses.

## Chapter 18 — Step 4: Wrap up

### 18.1 At 10× scale

10× = 50M msg/sec. ~400 brokers. Same architecture, more boxes.

### 18.2 At 100× scale

100× = 500M msg/sec. The pressure becomes operational:
- **Cross-broker network bandwidth** (replication is the dominant
  network user).
- **Disk I/O on every broker** (writes are 3× because of
  replication).
- **Cross-region replication** (MirrorMaker / Confluent Replicator)
  for disaster recovery.

Sometimes 100× systems separate the broker (stateless) from storage
(BookKeeper / object storage) — this is Pulsar's design and Confluent
Cloud's. The trade-off: more components, lower per-broker hardware
needs.

### 18.3 Failure modes

| Failure | Mitigation |
|---|---|
| Broker crash | Followers in ISR are promoted; clients refresh metadata |
| Slow consumer | Producer back-pressures (queue fills); consumer falls behind on offsets; alert |
| Network partition between brokers | Min-ISR refuses writes if too few replicas reachable |
| Disk failure | Replica rebuilt from peers; rate-limit recovery |
| Poison message | Skip + dead-letter; never block the partition for the group |
| Hot partition | Salt the key; over-partition |
| ZK / KRaft quorum loss | Cluster halts metadata ops; data ops continue briefly |

### 18.4 What's out of scope

- **Per-message TTL.** Use SQS / RabbitMQ if you need this.
- **Strict global ordering.** Inherent to partitioning.
- **Sub-millisecond p99.** Kafka is throughput-optimized; for
  microsecond latency look at NATS or Redis Streams.
- **HTTP-friendly clients.** Kafka's TCP protocol is custom; REST
  proxies exist but add a hop.

### 18.5 Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Partitioned log | Linear horizontal scale | No global ordering |
| Replication factor 3 | Tolerates 2 broker failures | 3× storage cost |
| `acks=all` | No loss after ack | Slower writes |
| Sequential writes + page cache + zero-copy | Fast on commodity disks | Need lots of disk per broker |
| ISR-only leader election | No silent data loss | Pause writes if ISR shrinks below min |
| Consumer commits offsets | Replayable, flexible | Consumers must remember their own state |
| KRaft for metadata | One less dependency | Newer; smaller operational history |
