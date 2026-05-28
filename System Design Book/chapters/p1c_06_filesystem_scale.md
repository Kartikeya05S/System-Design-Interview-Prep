# Scaling the File System to a Distributed Store (S3 / HDFS-style)

The LLD is an in-memory FS with a single root and a single user. The
distributed-systems version is **object storage** — S3, GCS, HDFS — where
"files" are immutable blobs spread across thousands of machines, accessed by
millions of clients, and the "directory tree" is more metadata than reality.

## What changes

- **Petabytes of data**, **billions of objects**, across many nodes.
- **Durability** beyond a single disk's failure.
- **Eventual consistency** typical (modern S3 is read-after-write).
- A **flat keyspace** (object keys), not a real tree — directories are
  prefixes, not nodes.

## Back-of-envelope

| Quantity | Estimate |
|---|---|
| Objects | 100B |
| Total size | 100 PB |
| Avg object size | 1 MB |
| Read QPS | 1M /sec; bursts higher |
| Write QPS | 100K /sec |
| Per-object metadata | ~1 KB |

## High-level design

<pre class="diagram">
                    ┌──────────────┐
   client ─PUT/GET─▶│ API gateway  │
                    └──────┬───────┘
                ┌──────────┴──────────┐
                ▼                     ▼
       ┌──────────────────┐  ┌──────────────────┐
       │ Metadata service │  │ Storage node     │
       │ (key → location) │  │ cluster          │
       └──────┬───────────┘  │ (chunks of data) │
              │              └──────────────────┘
              ▼
       ┌──────────────────┐
       │ Metadata DB      │   (sharded; e.g. Spanner / Cassandra)
       └──────────────────┘
</pre>

Two systems, separated:

- **Metadata**: object key → location of its chunks. Small but heavily
  trafficked; sharded SQL/NoSQL.
- **Data**: actual bytes, stored as fixed-size chunks (e.g., 64 MB) on
  storage nodes; **replicated 3× or erasure-coded** for durability.

## The interesting problems

### Durability via erasure coding

3× replication is wasteful at petabyte scale. **Reed-Solomon erasure coding**
splits an object into K data chunks and M parity chunks; any K of the K+M
chunks can reconstruct the original. Typical (K=10, M=4): can survive 4
chunk losses with only 1.4× storage overhead (vs 3× for replication).

The cost: reconstructing a missing chunk requires reading K others —
expensive. So hot/recent objects use replication; cold objects shift to
erasure coding. Two tiers, the same way Inventory uses hot + cold DBs.

### Directory listing isn't real

In a flat keyspace, listing "directory" `photos/2026/` means scanning all
keys with that prefix. The metadata DB indexes by key (a sorted index), so
prefix scans are cheap; "list directory" returns up to N keys + a cursor.

This is why the LLD's tree-of-`Directory` becomes a **prefix index** at
scale. The model is fundamentally different — and that mental shift is the
chapter's main lesson.

### Consistency

S3 famously moved from eventual-consistency to strong read-after-write in
2020. How? The **metadata** layer always returned the latest write
(linearizable on key); the **data** layer was already strongly consistent
within a write. The combination took years of engineering. The interview
takeaway: **separate metadata from data, and make metadata the lineariza-
bility line**.

## The Composite/Command pattern at scale

- **Composite** survives: each "directory" is an in-memory iterator over
  matching keys; recursion still walks parents.
- **Command** survives in the client SDK: `mkdir`, `cp`, `ls`, `mv` are
  client-side commands that translate to one or more metadata + data
  operations.

What changes is who owns state: in the LLD the tree owns the state; in the
distributed FS the **metadata service** owns the state, and clients are
stateless.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Metadata / data split | Independent scaling, security models | Two systems to operate |
| Erasure coding | 1.4× overhead | Slower reconstruction |
| Flat keyspace + prefix index | Cheap listing; trivial sharding | "Directory" is a fiction |
| Strong read-after-write | Predictable for clients | Metadata layer is the bottleneck |

<div class="revision" markdown="1">

**Revision card — Distributed FS**

- **Metadata vs data, separated.** Metadata layer is the linearizability
  point.
- **Flat keyspace + prefix scan** replaces the tree model from the LLD.
- **Erasure coding (K+M)** for cold storage; replication for hot.
- The LLD's Composite/Command models persist on the client side; ownership
  shifts to the metadata service.

</div>
