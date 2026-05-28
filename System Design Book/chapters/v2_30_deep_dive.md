# Distributed Systems Deep Dive

This is the chapter that separates "competent" from "stands out." Six
topics that most candidates *can* drop into a conversation by name, but
few can actually explain when an interviewer pushes. None of them is
research-paper depth — each is one diagram, one walkthrough, one
trade-off you can recite confidently.

---

## 1. Raft consensus

**The problem.** A small set of nodes must agree on the order of
operations (which is leader, what's the next log entry) even when nodes
crash or the network partitions.

**The idea.** One **leader** at a time accepts writes; followers
replicate the leader's log. Agreement requires a **majority** (a
quorum) — so any partition with less than a majority simply cannot make
progress, and the majority partition is safe.

### Three roles

<pre class="diagram">
   ┌──────────┐    heartbeat    ┌──────────┐
   │ Leader   │ ──────────────▶ │ Follower │
   │ (Node A) │ ◀───── ack ──── │ (Node B) │
   └─────┬────┘                 └──────────┘
         │ heartbeat
         ▼
   ┌──────────┐
   │ Follower │
   │ (Node C) │
   └──────────┘

   Leader missing heartbeats → Candidate → election → new Leader
</pre>

Every node is in one of three states: **Follower**, **Candidate**, or
**Leader**. Leaders send periodic heartbeats. If a follower misses
heartbeats for a randomized timeout, it becomes a candidate, increments
its **term**, and requests votes. A candidate that wins a majority
becomes leader for the new term.

### Two safety rules

1. **Election restriction.** A candidate's log must be **at least as
   up-to-date** as the majority to win. This prevents a stale candidate
   from becoming leader and overwriting committed entries.
2. **Log matching.** If two logs agree at index *i* with term *t*, they
   agree on every entry before *i*.

### How a write becomes "committed"

```text
1. Client sends write to leader.
2. Leader appends to its own log (uncommitted).
3. Leader sends AppendEntries to followers (in parallel).
4. Once a MAJORITY have appended, the leader marks the entry COMMITTED
   and applies it to its state machine.
5. Leader returns success to the client.
6. Followers learn the commit index on the next heartbeat and apply.
```

The single most important property: **once committed, an entry survives
any node failure** as long as a majority stays alive.

### When to invoke Raft in a design

- **The cluster brain** (which broker is leader for which Kafka partition,
  which shard is in the In-Sync Replica set). Kafka's KRaft, etcd, and
  ZooKeeper all do this.
- **Distributed locks** with fencing tokens (etcd, Consul).
- **Configuration** that must be globally consistent.

You *don't* run user data through Raft. Raft serializes everything
through one leader — fine for low-volume metadata, terrible for high-
volume user writes.

> **Interview line.** *"I'd run the cluster's metadata (leader election,
> shard assignment) through a small Raft quorum — three or five nodes —
> and keep the data plane out of it entirely."*

---

## 2. Vector Clocks (and why "happened-before" matters)

**The problem.** In a distributed system, "what time did this event
happen?" doesn't have a clean answer. Clocks drift; network messages
arrive out of order. We often need to know whether event A happened
before event B, or they happened concurrently — without trusting
wall-clock time.

**The idea.** Each node maintains a **vector** of counters, one per
node. On every local event, the node increments its own slot. On every
message send, the node attaches its current vector. On receive, the
node updates each slot to the max of its own and the incoming.

```text
3 nodes A, B, C. Vector at A is (a, b, c).

   A: (1,0,0)         A does op  → its slot increments
   A: (2,0,0)         A does another op
   A → B: msg (2,0,0)
   B: (0,0,0) → max((0,0,0), (2,0,0)), then bump own slot → (2,1,0)
   B: (2,2,0)         B does an op
   C: (0,0,0)         C concurrent op → (0,0,1)
```

### Comparing two events

Vector `U` **happened-before** `V` iff:
- For every component, `U[i] <= V[i]`, **and**
- `U != V` (at least one strict less-than).

Otherwise, `U` and `V` are **concurrent** — neither preceded the other.

In the example, B's `(2,2,0)` happened-after A's `(2,0,0)` (causally
descended), but `(2,2,0)` and `(0,0,1)` are **concurrent** — neither
caused the other.

### When this shows up

- **Dynamo / Riak** uses vector clocks (or a refined "dotted version
  vector") to detect concurrent writes to the same key. Concurrent
  writes are surfaced to the app as conflicts to be resolved.
- **Operational transformation** systems use a related notion.
- **Distributed debugging** — Lamport timestamps (a scalar simpler
  cousin) order events when wall-clock order is unreliable.

> **Interview line.** *"For a multi-master write store I'd use vector
> clocks to detect concurrent writes; conflicts are surfaced to the app
> or resolved by a CRDT."*

---

## 3. CRDTs (Conflict-free Replicated Data Types)

**The problem.** Two users editing the same document, no central
authority, frequent network partitions. We want both edits to apply,
the documents to **converge** when partitions heal, and never to lose
data.

**The idea.** Design the data type so that **any sequence of
concurrent operations commutes** — applying them in any order
produces the same final state.

### Two flavors

**State-based CRDTs (CvRDT).** Replicas exchange full state; merging
state is a join operation (a monotonic semilattice). Example: a
**G-Counter** is a vector of per-node counters; merge is element-wise
max.

```text
Node A: counter = [3, 0, 0]
Node B: counter = [0, 2, 0]
After exchange: both = [3, 2, 0]
Total = 5
```

**Operation-based CRDTs (CmRDT).** Replicas broadcast operations
(through reliable causal broadcast); operations are designed to be
commutative.

### Common building blocks

| CRDT | What it is | Used for |
|---|---|---|
| **G-Counter** | Grow-only counter (vector of increments per node) | Likes, views |
| **PN-Counter** | Two G-Counters: positive and negative | Account balance (with care) |
| **OR-Set** | Observed-Remove set; tag each add with a unique id | Group membership |
| **LWW-Register** | Last-Writer-Wins value with a timestamp | Settings, simple keys |
| **RGA / Logoot / Treedoc** | Convergent text sequence | Real-time collaborative editing |

### Why text editing is hard with CRDTs

In a string CRDT, "insert 'X' at position 10" is wrong — both editors
may have a different "position 10" after their concurrent edits.
Instead, every character has a **stable identifier** (often a fractional
position between its neighbors). Insertions reference identifiers, not
indices. The string is rebuilt by sorting identifiers.

Google Docs originally used **Operational Transformation** (OT), which
is the older alternative — transforming concurrent ops against each
other to preserve intent. Modern collaborative editors increasingly use
CRDTs (Notion, Figma, Linear).

> **Interview line.** *"For a collaborative editor I'd use a sequence
> CRDT like RGA — every character has a stable identifier and concurrent
> inserts/deletes commute, so no central server is required to merge."*

---

## 4. Stream-Processing Semantics (exactly-once)

**The problem.** A stream processor reads from a source (Kafka), does
some work, writes to a sink (DB, another topic). Failures can produce
duplicates ("at-least-once") or losses ("at-most-once"). For correctness,
we want **exactly-once** — easier said than done.

### Three ingredients

**1. Replayable source.** The source must let us re-read from a known
offset. Kafka does this naturally.

**2. Idempotent or transactional sink.** Either the sink dedups by an
application-supplied key, or the sink supports atomic
write-with-offset-commit.

**3. Atomic commit of offset + output.** The processor must record
"I produced output X and consumed up through offset Y" as one atomic
step. Otherwise a crash leaves you with the output in the sink but
no offset commit → reprocessing → duplicate.

### Two production architectures

**Idempotent sink** (the simpler one):

```text
record → process → write to sink with key = (input_offset)
                  → commit input offset
```

If the processor crashes after writing but before committing, on
restart it reprocesses and writes again — but the sink dedups by key.
The result: exactly-once *effect*.

**Kafka transactions** (when source + sink are both Kafka):

```text
beginTransaction()
  produce(output_topic, msg)
  sendOffsetsToTransaction(input_offsets)
commitTransaction()       (or abortTransaction on failure)
```

Kafka's transactional producer makes "produce output + commit input
offset" atomic. Flink and Kafka Streams use this pattern internally.

### Windowing and watermarks

Stream processing also has to handle **late events**: a click event
from 2 seconds ago that arrives *now*. The processor uses:

- **Event time** (the timestamp on the event itself), not processing
  time.
- **Windows** that aggregate events by event-time bucket.
- **Watermarks** — a moving threshold ("I've seen all events up to time
  W"). A window closes when the watermark passes its end.
- **Allowed lateness** — accept late events for a bit after the window
  closes, then drop or send to a side-output.

> **Interview line.** *"For exactly-once between Kafka topics I'd use
> the transactional producer to commit the output write and the input
> offset atomically. For windowed aggregations I'd use event-time
> windows with a watermark-based close, plus a small allowed-lateness
> buffer."*

---

## 5. LSM-Trees vs B-Trees

**The problem.** Two storage engine families dominate modern databases.
They have very different write-vs-read trade-offs.

### B-Tree (Postgres, MySQL, SQLite)

A balanced tree where each node holds many keys. Writes do **in-place
updates** on disk pages.

| Property | Notes |
|---|---|
| Reads | Fast: O(log n) tree walk; typically 3–4 disk reads |
| Writes | Slower under high write rate (in-place updates → fsync) |
| Range scans | Fast (leaves are linked) |
| Space efficiency | High; in-place |
| Best for | Read-heavy workloads, OLTP with mixed read/write |

### LSM-Tree (Cassandra, RocksDB, LevelDB, DynamoDB internals)

Writes go to a **memtable** (in-memory). When the memtable fills, it's
flushed to disk as an **immutable sorted file (SSTable)**. Background
"compaction" merges SSTables.

<pre class="diagram">
   write ─▶ memtable (RAM)
                │ fills up
                ▼
            flush to disk as SSTable_L0
                │
   compaction (background, periodic):
       SSTable_L0 + ... → SSTable_L1 (bigger, sorted)
       SSTable_L1 + ... → SSTable_L2
       ...
</pre>

| Property | Notes |
|---|---|
| Writes | Very fast (sequential append to memtable + flush) |
| Reads | Slower: check memtable + every SSTable level; Bloom filter helps |
| Range scans | Fast within one SSTable; multi-level scans are merged |
| Space | Worse (multiple SSTables until compaction merges); write amplification |
| Best for | Write-heavy workloads, time-series, log-style data |

### When to pick which

- **Transactional, mixed-workload, joins**: B-Tree (Postgres / MySQL).
- **High write rate, simple key-value or wide-column access**: LSM
  (Cassandra, RocksDB, DynamoDB).
- **The Search Engine's segment files**: a specialized LSM-like model
  (immutable sorted indexes + merges).

> **Interview line.** *"At write rates above what one Postgres primary
> can handle, I'd consider an LSM-based store like Cassandra. Reads pay
> a Bloom-filter-mitigated cost; writes are basically sequential appends
> and that's why throughput scales."*

---

## 6. 2PC vs Saga (distributed transactions in practice)

**The problem.** A business operation touches two services that own
different databases. Either both must commit, or neither.

### Two-Phase Commit (2PC)

A coordinator runs the dance:

```text
Phase 1 — Prepare:
   coordinator → participant_A: "can you commit?"
   participant_A: locks rows; says YES (or NO)
   coordinator → participant_B: "can you commit?"
   participant_B: locks rows; says YES (or NO)

Phase 2 — Commit / Abort:
   if all said YES: coordinator → all: "commit"
   else:            coordinator → all: "abort"
```

**Why it's painful:**

- **Blocking.** Participants hold locks between phase 1 and phase 2 —
  if the coordinator crashes mid-protocol, locks stay held until manual
  recovery.
- **Cross-system locks.** Two services lock rows in their respective
  DBs across a network round trip. Throughput tanks.
- **Coupling.** The coordinator must know all participants; failure of
  any participant can hang the whole transaction.

### Saga

A **sequence of local transactions**, each with a defined
**compensating action** that semantically undoes it.

```text
order   = createOrder()                 // local TX in Order service
charge  = chargeCard()                   // local TX in Payment service
ship    = createShipment()               // local TX in Shipping service

If shipment fails:
  refundCharge()
  cancelOrder()
```

The compensations run in **reverse order**. They're not actual
rollbacks — they're business-level undoes (a refund is *not* the
reversal of a charge; it's a new transaction with the opposite effect).

### Two flavors of Saga

- **Orchestration.** A central Saga orchestrator drives the steps and
  compensations. Easier to reason about; the orchestrator is one more
  service.
- **Choreography.** Each service listens for events from the previous
  step and emits its own; compensation events flow backward on failure.
  No orchestrator; harder to reason about as the graph grows.

### When to pick which

| If your operation… | Pick |
|---|---|
| Spans **two services within one trusted boundary**, short-lived, low frequency | 2PC is sometimes still OK |
| Spans **microservices**, possibly with humans in the loop, can take seconds–hours | **Saga** |
| Touches a payment provider or any external system | **Saga** (external systems don't speak 2PC) |
| Must be **eventually consistent** but not strictly atomic | **Saga** |

This is why every real-world distributed payment / order / fulfillment
system in this book is a Saga — and why the Booking and Inventory
chapters lean on compensating actions instead of distributed locks.

> **Interview line.** *"I'd avoid 2PC across services — it blocks
> participants and is fragile to coordinator failure. A Saga with
> compensating actions gives me eventual consistency without locks. The
> price is that the compensations are business-level and I have to
> design them carefully."*

---

## How to wield this chapter

These six topics are the **vocabulary of strong system-design
conversations**. Memorize the one-line summary, the picture, and the
"interview line" for each. When an interviewer pushes:

- *"How would multiple regions stay in sync?"* — **CRDTs** for low-
  consistency state; **Raft per region** with eventual replication.
- *"What if the coordinator crashes mid-write?"* — **Saga, not 2PC.**
- *"How do you store this much write traffic?"* — **LSM-tree-based
  store.**
- *"Two users edit the same row at the same time, no coordinator?"* —
  **Vector clocks** to detect; **CRDT or app-resolution** to merge.
- *"Does this stream pipeline lose or duplicate data?"* —
  **Transactional producer for exactly-once; idempotent sink
  otherwise.**

The win isn't reciting the name — it's **knowing which one fits the
problem in front of you** and being able to draw the picture without
hesitating.

<div class="revision" markdown="1">

**Revision card — Deep Dive**

- **Raft.** Leader + followers; majority commit. Use it for cluster
  metadata, not for the data plane.
- **Vector clocks.** Detect causal vs concurrent events without trusting
  wall-clock time. Used in Dynamo-style stores.
- **CRDTs.** Design the data type so concurrent ops commute. Counters,
  sets, sequence CRDTs (text editing).
- **Stream exactly-once.** Replayable source + idempotent sink, OR
  transactional commit of (output + offset).
- **LSM vs B-Tree.** LSM = fast writes via memtable + immutable
  SSTables + compaction; B-tree = fast reads, in-place updates.
- **2PC vs Saga.** 2PC blocks and fails on coordinator crash; Saga is
  local TX + compensating action. Microservice operations → Saga.

</div>
