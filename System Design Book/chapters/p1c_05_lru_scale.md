# Scaling LRU Cache to a Distributed Cache

The LLD's `HashMap + DLL` is exactly what one Redis or Memcached node does
in-memory. Scaling means **clustering** those nodes — and that lifts every
hard problem we've avoided in this book: consistent hashing, replication,
eviction storms, hot keys.

## What changes

- The cache lives **across many nodes** in a cluster.
- Many client applications share it; **failure of one node** must not lose
  much.
- A single hot key can take down a node; the cluster must mitigate that.
- Adding capacity (more nodes) must **not** remap most keys.

## Back-of-envelope

| Quantity | Estimate |
|---|---|
| Working set | 100M keys × 1 KB ≈ **100 GB** |
| Node size | 32 GB → 4–6 nodes (plus replicas) |
| Read QPS (peak, cluster-wide) | 5M /sec |
| Per-node ops/sec | 100K–1M (Redis range) |
| Hit rate target | 95% (DB sees only 5% of reads) |

## High-level design

<pre class="diagram">
   client A ──┐                           Redis cluster
              │                       ┌────────────────────────┐
   client B ──┼─▶ smart client / proxy │  shard 1  shard 2  ...│
              │   (consistent hashing) │   |          |        │
   client C ──┘                       │  repl.    repl.       │
                                       └────────────────────────┘
                                              │
                                              ▼ async repl.
                                       follower replicas
</pre>

## The interesting problem: minimizing re-mapping

Naive `hash(key) mod N` re-maps most keys when N changes. **Consistent
hashing** keeps it to `1/N` of keys.

<pre class="diagram">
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
</pre>

Each node is placed at hash positions on a ring (with **virtual nodes** —
many positions per server to smooth load); a key lives on the first server
clockwise from its hash. Adding a server steals only the keys between its
new position and the predecessor.

## Hot key problem

One viral key getting 1M ops/sec lands on one node, melting it. Three layers
of defence:

- **Client-side L1 cache** (in-process LRU, short TTL) absorbs duplicate
  reads.
- **Key splitting**: `hot_key:0`, `hot_key:1`, …, `hot_key:N`. Clients pick
  one at random; writes broadcast.
- **Request coalescing** at the proxy: if 1000 misses for the same key arrive
  within 5ms, fire one DB load and fan the result out.

## Replication and failover

Each shard has a **leader + followers**; followers are async-replicated.
Reads can hit either; writes go to the leader. Failover promotes a follower
when the leader misses heartbeats.

The standard trade-off: async replication means failover can lose seconds of
data. For cache that's usually fine (the next read repopulates from DB). For
the rare "must not lose" case, use sync replication or a quorum store.

## Eviction in a cluster

Each node runs LRU (or W-TinyLFU in modern systems) **independently**. The
cluster doesn't share an eviction view — and shouldn't. The LRU is local;
the only cluster-wide concern is overall hit rate, which you monitor and
scale shards against.

## What the LLD taught that still matters

- **The HashMap-plus-DLL trick still applies** inside each node.
- **Method-level locking** is replaced by Redis's single-threaded I/O loop
  (which is the same idea: one thread per shard).
- **LRU vs LFU is still a live question** — modern caches (Caffeine,
  Redis with `volatile-lfu`) mix both via W-TinyLFU.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Consistent hashing | ~1/N keys move on resize | Slightly less even than rendezvous hashing |
| Async replication | Fast, simple | Some data loss on failover |
| Key splitting for hot keys | Survives single-key surges | Writes get expensive (broadcast) |
| Per-node LRU | Local decisions; no coordination | No global eviction view |

<div class="revision" markdown="1">

**Revision card — Distributed Cache**

- **Each node = the LLD design** (HashMap + DLL). Cluster wraps it.
- **Consistent hashing with virtual nodes** keeps re-mapping at ~1/N.
- **Hot keys**: client L1 cache + key splitting + request coalescing.
- **Leader-follower per shard**, async replication; failover may lose seconds.
- The cache is **always a hint** — the DB is the truth.

</div>
