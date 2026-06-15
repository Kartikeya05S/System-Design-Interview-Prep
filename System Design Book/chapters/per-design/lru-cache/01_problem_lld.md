<div class="title-page">
<div class="title">LRU Cache</div>
<div class="subtitle">A Complete System Design — LLD + Scaling to a Distributed Cache</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

A fixed-size cache that evicts the **least recently used** entry
when full. The interview ask: **every operation in O(1)**. It's
the cleanest data-structure trick in computer science, and the
answer generalizes — every HLD design in this series leans on a
cache somewhere.

# Part I — The Problem

## Chapter 1 — What an LRU cache does

```text
cache.put("k1", "v1")   → stored
cache.put("k2", "v2")   → stored
cache.get("k1")          → "v1" (k1 is now MRU)
cache.put("k3", "v3")   → k2 evicted (least recently used)
cache.get("k2")          → null
```

The simple version: a fixed-size key-value store that, when full,
evicts whichever entry was least recently accessed. **Both
read and write operations must update recency.**

## Chapter 2 — Requirements

### Functional
- `get(key)` → value or null. Updates recency.
- `put(key, value)` → insert / update. Evict LRU on capacity.
- `remove(key)` → delete.
- All operations **O(1)**.
- Thread-safe.

### Non-functional
- Generic types `<K, V>`.
- **Predictable memory** (bounded by capacity).
- **Efficient under concurrent access.**

### Out of scope
- Persistence.
- Distributed clustering (covered in scale-up).
- TTL-based expiration.

## Chapter 3 — One sentence

> *"A fixed-capacity LRU cache combining a HashMap (for O(1)
> lookup) with a doubly-linked list (for O(1) eviction at tail
> and O(1) move-to-front on access)."*

# Part II — Low-Level Design

## Chapter 4 — The hard part

**O(1) for both access (recency update) and eviction (remove the
oldest).**

- `HashMap`: O(1) lookup. But how do we know which entry is
  least recent?
- `LinkedList`: O(1) eviction at the head/tail. But how do we
  find an entry in O(1)?

**Neither alone works.** The trick is **combining them**: a HashMap
whose values are **nodes in a doubly-linked list**.

## Chapter 5 — The design

```text
        head                                          tail
         │                                              │
         ▼                                              ▼
   ┌─────────┐    ┌─────────┐    ┌─────────┐    ┌─────────┐
   │ k:'a'   │ ⇄  │ k:'b'   │ ⇄  │ k:'c'   │ ⇄  │ k:'d'   │
   │ v: 1    │    │ v: 2    │    │ v: 3    │    │ v: 4    │
   └────┬────┘    └────┬────┘    └────┬────┘    └────┬────┘
        │              │              │              │
        └─── map: { 'a':•, 'b':•, 'c':•, 'd':• } ────┘
              (each key points at its node above)

   get('c') :  move c to head        ────▶  c, a, b, d
   put new key when full : evict tail (d), put new at head
```

**Reading the diagram.** Two structures that work together:

- **Doubly-linked list** (head ⇄ ... ⇄ tail): order by recency.
  Head = most recently used; tail = least recently used.
- **HashMap**: key → node in the DLL.

A `get` walks the map (O(1)), then moves the node to head via DLL
pointers (O(1)). A `put` adds at head (O(1)); if full, removes
tail (O(1)).

**The doubly-linked part matters**: a singly-linked list can't
remove a node in O(1) because removal needs the predecessor.

## Chapter 6 — Code walkthrough

```java
public class LRUCache<K, V> {
    private final int capacity;
    private final Map<K, Node<K, V>> map = new HashMap<>();
    private final DoublyLinkedList<K, V> dll = new DoublyLinkedList<>();

    public synchronized V get(K key) {
        if (!map.containsKey(key)) return null;
        Node<K, V> node = map.get(key);
        dll.moveToFront(node);
        return node.value;
    }

    public synchronized void put(K key, V value) {
        if (map.containsKey(key)) {
            Node<K, V> node = map.get(key);
            node.value = value;
            dll.moveToFront(node);
        } else {
            if (map.size() == capacity) {
                Node<K, V> lru = dll.removeLast();
                if (lru != null) map.remove(lru.key);
            }
            Node<K, V> n = new Node<>(key, value);
            dll.addFirst(n);
            map.put(key, n);
        }
    }

    public synchronized void remove(K key) {
        if (!map.containsKey(key)) return;
        Node<K, V> node = map.get(key);
        dll.remove(node);
        map.remove(key);
    }
}
```

**Three details:**

1. **`synchronized` on every method** — atomic compound operations.
2. **`Node` holds its key** so eviction can `map.remove(lru.key)`.
3. **Capacity check is on `map.size()`, not `dll`.** They're
   always in sync (both updated atomically inside the synchronized
   block).

## Chapter 7 — The DLL helper

```java
class DoublyLinkedList<K, V> {
    private Node<K, V> head;
    private Node<K, V> tail;

    void addFirst(Node<K, V> node) {
        node.prev = null;
        node.next = head;
        if (head != null) head.prev = node;
        head = node;
        if (tail == null) tail = node;
    }

    void moveToFront(Node<K, V> node) {
        if (node == head) return;
        remove(node);
        addFirst(node);
    }

    Node<K, V> removeLast() {
        if (tail == null) return null;
        Node<K, V> node = tail;
        remove(node);
        return node;
    }

    void remove(Node<K, V> node) {
        if (node.prev != null) node.prev.next = node.next;
        else head = node.next;
        if (node.next != null) node.next.prev = node.prev;
        else tail = node.prev;
        node.prev = node.next = null;
    }
}
```

**Standard DLL operations.** Each is O(1). Worth practicing
writing on a whiteboard — interviewers love asking for the
implementation.

## Chapter 8 — Variants worth knowing

| Variant | What | Use case |
|---|---|---|
| **LRU** (this chapter) | Evict least-recently-used | Default; recency proxy for "useful" |
| **LFU** | Evict least-frequently-used | When workload re-reads stable hot set |
| **TTL cache** | Evict on expiry, not capacity | Where stale data is the hazard |
| **Segmented LRU** | Two LRU lists (probation + protected) | Reduces "one-hit wonder" pollution |
| **W-TinyLFU** (Caffeine) | Frequency sketch + LRU | Production default in modern Java |

A common pivot: **"now make it LFU"**. The shape changes — you
need a **doubly-linked list per frequency level**, plus a map
"which level is this key on". O(1) is still achievable.

## Chapter 9 — Concurrency

Method-level `synchronized` is the simplest correct answer. Two
upgrades worth mentioning:

| Approach | Take | Pay |
|---|---|---|
| `synchronized` per method | Simple, correct | All operations serialized |
| **Stripe-locked** (Guava's `Striped`) | N internal locks; `hash(k) % N` | Better throughput; mild complexity |
| **Lock-free / CAS** | Maximum throughput | Complex; see ConcurrentLinkedHashMap |

For an interview, `synchronized` is the right starting point;
naming the stripe-locked upgrade is the senior signal.

## Chapter 10 — Tests

| Scenario | Assertion |
|---|---|
| put, get | Returns the value |
| put, capacity reached, new put | Evicts LRU |
| get on evicted key | Returns null |
| get updates recency | Subsequent put evicts the actually-LRU |
| 1000 concurrent puts | No corruption; final size = capacity |
| remove then get | Returns null |

## Chapter 11 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| HashMap + DLL | O(1) get/put/evict | Slightly more memory than a plain array |
| `synchronized` | Simple, correct | Single lock serializes readers |
| Bounded by capacity | Predictable memory | May evict a hot key for a one-shot |
| Generic types | Reusable | Boxing for primitives |

# Part III — Scaling to a Distributed Cache

## Chapter 12 — From in-process to Redis cluster

The LLD's `HashMap + DLL` is **exactly what one Redis or
Memcached node does in-memory**. Scaling means clustering those
nodes.

### 12.1 Architecture

```text
   client A ──┐                           Redis cluster
              │                       ┌────────────────────────┐
   client B ──┼─▶ smart client / proxy │  shard 1  shard 2  ...│
              │   (consistent hashing) │   |          |        │
   client C ──┘                       │  repl.    repl.       │
                                       └────────────────────────┘
                                              │
                                              ▼ async repl.
                                       follower replicas
```

### 12.2 Consistent hashing

Naive `hash(key) mod N` re-maps most keys when N changes.
**Consistent hashing** keeps it to `1/N` of keys:

```text
                    Ring of 0..2^32-1
                          0
                          │
                ●A ────────────── ●B
                   ◀ keys here go to B
                          │
                ●C ────── │ ───── ●D
                          │
              ●K1 (hash X)  → first server clockwise
              ●K2 (hash Y)  → ...
```

Each node placed at multiple positions on the ring (**virtual
nodes**) to smooth load. Adding a server steals only the keys
between its position and predecessor.

### 12.3 Hot-key problem

One viral key getting 1M ops/sec lands on one node, melting it.
Three layers of defence:

- **Client-side L1 cache** (in-process LRU, short TTL) absorbs
  duplicate reads.
- **Key splitting**: `hot_key:0`, `hot_key:1`, ..., `hot_key:N`.
  Clients pick one at random; writes broadcast. Spreads load N×.
- **Request coalescing** at the proxy: 1000 misses for same key
  in 5ms → one DB load, fan-out result.

### 12.4 Replication and failover

Each shard has a **leader + followers**; followers
async-replicated. Reads can hit either; writes go to leader.
Failover promotes a follower when leader misses heartbeats.

Async replication means failover can lose seconds of data. For
**cache** that's usually fine (next read repopulates from DB).

### 12.5 What the LLD taught that still matters

- **HashMap + DLL** is still the per-node implementation.
- **Method-level locking** → Redis's single-threaded I/O loop
  (same idea: one thread per shard).
- **LRU vs LFU vs W-TinyLFU** is still a live question; Caffeine
  has set the modern default.
- **The cache is always a hint** — DB is the truth.

## Chapter 13 — Wrap-up

**What survives**: the HashMap + DLL data structure. Each Redis
shard internally uses this (or a variant). Cluster wraps it.

## Chapter 14 — Revision card

<div class="revision" markdown="1">

**Revision card — LRU Cache**

**LLD**
- **HashMap + DLL** = O(1) for get/put/remove + O(1) eviction.
- The **map points at a DLL node** so move-to-front is O(1).
- Method-level `synchronized` is the standard correct answer.
- **LFU is the natural follow-up**: list-per-frequency.

**Scale-up (distributed cache)**
- **Each node = the LLD design.**
- **Consistent hashing with virtual nodes** for cluster
  membership; ~1/N re-mapping on resize.
- **Hot keys**: client L1 + key splitting + request coalescing.
- **Async replication**; failover may lose seconds.
- **Cache is always a hint**; DB is the truth.

**Hard part**: O(1) for both access and eviction. Solved by the
HashMap + DLL combo.

</div>

## Chapter 15 — Elevator pitch

> *"A fixed-capacity LRU cache combining a HashMap for O(1)
> lookup with a doubly-linked list for O(1) move-to-front and
> O(1) tail-eviction. Each entry is a DLL node referenced by
> the map. `get` updates recency by moving the node to head;
> `put` adds at head, evicting the tail if full. Method-level
> `synchronized` is correct. At distributed scale, each Redis
> node is this design; consistent hashing puts the cluster
> together; hot keys are mitigated with client L1 + key
> splitting + request coalescing."*
