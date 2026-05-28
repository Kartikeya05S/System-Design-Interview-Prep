# Scaling the Text Editor to a Real-Time Collaborative Editor

Google Docs, Notion, Figma, Linear — all of them are this LLD blown up
to N concurrent editors with no central authority. The pattern question
is the famous one: **CRDT or OT?** This addendum walks the production
shape and where the LLD's local undo fits.

## What changes

- **N users editing the same document concurrently** with no human
  conflict resolution.
- **Real-time presence** — cursors, selections, who's typing where.
- **Strong eventual consistency** — everyone converges to the same
  document if edits stop.
- **Local undo/redo per user**, not "undo the other person's edit."
- **Offline editing** that merges cleanly when the user comes back online.

## Back-of-envelope

| Quantity | Estimate |
|---|---|
| Concurrent docs being edited | 100K |
| Avg concurrent editors / doc | 1.5 (most are solo) |
| Hot docs (10+ editors) | a few hundred |
| Ops / sec (cluster-wide) | ~50K |
| Doc storage | text + history; tens of TB across all users |

## High-level design

<pre class="diagram">
   editor ── WebSocket ──▶ ┌──────────────────┐
                            │ Realtime gateway │
                            └────┬─────────────┘
                                 │ ops
                                 ▼
                      ┌────────────────────────┐
                      │ Doc service (actor per │
                      │  document; OT or CRDT) │
                      └──────┬─────────────────┘
                              │ snapshot + op log
                              ▼
                      ┌────────────────────────┐
                      │ Doc storage (snapshot  │
                      │ + operation log)       │
                      └────────────────────────┘
</pre>

## The interesting problem: CRDT vs OT

The Deep Dive chapter covers CRDTs at depth. The choice in a nutshell:

| | OT (Operational Transformation) | CRDT (RGA/Logoot/etc.) |
|---|---|---|
| **Idea** | Transform concurrent ops against each other to preserve intent | Design ops so concurrent ones commute by construction |
| **Server role** | Mandatory — central transformer + serializer | Optional — peers can converge directly |
| **Maturity** | Older; Google Docs (originally) used it | Newer; Figma, Notion, Linear use CRDT variants |
| **Complexity** | Notoriously subtle (many wrong implementations) | Mathematically cleaner; more memory overhead per char |
| **Offline** | Difficult; ops queued for replay | Natural; ops just commute when reconnected |

**Default modern choice: CRDT** — the math is friendlier, offline support
is free, and the slight per-character memory overhead is acceptable for
text. For very large documents (a 50K-line code file) some products go
back to OT for memory reasons.

## Each document is an actor

Same shape as Chess and TTT. A document at any moment has **one active
actor** in the cluster (consistent-hashed by `docId`). The actor:

1. Receives operations from the gateway.
2. Applies them to its in-memory CRDT/OT model.
3. **Broadcasts the result** to all other connected clients of that doc.
4. **Persists** ops to the operation log; periodically writes a snapshot.

When the actor crashes, the new actor loads the latest snapshot + log
tail and resumes. Slight latency blip; no data loss.

## Per-user undo lives client-side

This is the subtle point. The LLD's undo-stack design **survives unchanged
on each client**:

- Each user's commands go onto **their own** undo stack.
- `Ctrl+Z` undoes *your* last action, even if a teammate edited after.
- In a CRDT, "undo" emits the inverse operation — which the teammates
  see as a new edit, not a reversion of their own work.

The Editor's `redoStack.clear()` on a new local action still applies —
but only for *your* new local actions. A teammate's edit doesn't clear
your redo line.

## Presence

Same pattern as Chat: each client publishes its cursor position; the
gateway broadcasts to other peers of the same doc. Cursors are
ephemeral (no persistence); a disconnect simply removes the cursor.

## Operational log + snapshots

```text
doc_ops (append-only)
  doc_id, seq, op_payload, by_user, ts

doc_snapshots  (periodic, e.g. every 1000 ops or 5 minutes)
  doc_id, snapshot_blob, up_to_seq, ts
```

A reload reads the latest snapshot, then applies ops above its `seq`.
Old logs and snapshots can be pruned past retention.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| CRDT over OT | Math clean; offline-natural | More memory per character |
| Actor per doc | Single writer per doc; clean | Memory per active doc |
| Snapshot + op log | Cheap reload; replayable | Two storage paths |
| Client-side undo | "Undo *my* action" semantics | Per-user undo stacks not shared |

<div class="revision" markdown="1">

**Revision card — Collaborative Editor**

- **CRDT** is the modern default; **OT** is the older alternative.
- **Actor per document** on a consistent-hashed cluster — same pattern as
  Chess / TTT.
- **Operational log + periodic snapshots** = cheap reload, replayable
  history.
- **Per-user undo lives on the client** — the LLD's Command + Memento
  stacks are unchanged.
- **Presence (cursors)** ride the same WebSocket fan-out; ephemeral.
- See the Deep Dive chapter for CRDT internals (RGA, identifier-based
  positions).

</div>
