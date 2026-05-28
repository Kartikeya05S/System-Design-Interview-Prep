# LRU Cache

A fixed-size cache that evicts the **least recently used** entry when full.
The textbook ask: every operation in O(1). It's a small chapter, but the data
structure trick is one of the cleanest in computer science, and the answer
generalizes — every chapter in Part II ends up leaning on a cache somewhere.

## Requirements

- `get(key)` returns the value (or null), and marks the key as recently used.
- `put(key, value)` inserts or updates; when at capacity, evict the least
  recently used.
- `remove(key)` deletes a key.
- All operations must be **O(1)**.
- Thread-safe — usable from multiple threads without corruption.

## The hard part

O(1) for both **access** (recency update) and **eviction** (remove the oldest).
A `HashMap` gives you O(1) lookup; a `LinkedList` gives you O(1) eviction at
the head — but lookup-and-move would be O(N). The trick is to combine them.

## Design

A `HashMap` from key to a node in a **doubly linked list (DLL)**. The map is
how you find a node in O(1); the DLL is how you move it to the front or evict
the tail in O(1).

<pre class="diagram">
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
   put new key when full : evict tail (d) and put the new node at head
</pre>

## Key code

The repo's `LRUCache.java`:

```java
public synchronized V get(K key) {
    if (!map.containsKey(key)) return null;
    Node<K,V> node = map.get(key);
    dll.moveToFront(node);
    return node.value;
}

public synchronized void put(K key, V value) {
    if (map.containsKey(key)) {
        Node<K,V> node = map.get(key);
        node.value = value;
        dll.moveToFront(node);
    } else {
        if (map.size() == capacity) {
            Node<K,V> lru = dll.removeLast();
            if (lru != null) map.remove(lru.key);
        }
        Node<K,V> n = new Node<>(key, value);
        dll.addFirst(n);
        map.put(key, n);
    }
}
```

Three details worth saying out loud:

1. The **DLL** is mandatory. A singly-linked list can't unlink a node in O(1)
   because removal needs the predecessor.
2. **Eviction key reference** — when you pop the tail, you need its `key` to
   remove from the map. The node stores both.
3. `synchronized` makes the whole compound operation atomic. Without it, two
   threads racing on the same hot key can corrupt the DLL.

## Variants worth knowing

| Variant | What | Use case |
|---|---|---|
| **LRU** (this chapter) | Evict least-recently-used | Default; recency proxy for "useful" |
| **LFU** | Evict least-frequently-used | When workload re-reads stable hot set |
| **TTL cache** | Evict on expiry, not capacity | Where stale data is the hazard |
| **Segmented LRU** | Two LRU lists (probation + protected) | Reduces "one-hit wonder" pollution |
| **W-TinyLFU** (Caffeine) | Frequency sketch + LRU | Production default in modern Java |

A common interview pivot is **"now make it LFU"**. The shape changes: you
need a doubly-linked list **per frequency level**, and a separate map for
"which level is this key on". O(1) is still achievable, just trickier.

## Concurrency notes

Method-level `synchronized` is the simplest correct answer and the one most
interviewers expect. Two trade-ups to mention:

- **Bucket-striped locking** (Guava's `Striped`) — N internal locks; each
  key uses `hash(k) % N`. Much higher throughput with mild added complexity.
- **Lock-free / CAS-based**. Possible (see ConcurrentLinkedHashMap), but
  for an interview, naming the trade-off is enough.

## Why this generalizes

Every Part II chapter ends up using a cache: URL Shortener uses LRU on `Redis`
for short-code lookups, Notification uses an LRU dedup window, Search caches
postings list segments. Knowing how the data structure works lets you reason
about *cache invalidation*, *eviction storms*, and *capacity sizing* in HLD —
not as a separate topic, but as the same one you just built.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| `HashMap + DLL` | O(1) get/put/evict | Slightly more memory than a plain array |
| `synchronized` | Simple, correct | Single lock serializes all readers |
| Capacity-based eviction | Predictable memory | Can evict a hot key for a one-shot |

<div class="revision" markdown="1">

**Revision card — LRU Cache**

- **HashMap + DLL** = O(1) for get/put/remove + O(1) eviction.
- The **map points at a DLL node** so you can move it to the front in
  constant time.
- Method-level `synchronized` is the standard correct answer.
- LFU is the natural next question; key insight is a *list per frequency*.
- This is the building block of every cache you'll mention in HLD.

</div>
