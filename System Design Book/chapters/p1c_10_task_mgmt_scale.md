# Scaling Task Management to a Real-Time Collaboration Platform

The LLD is single-process CRUD. Jira / Linear / Asana are real-time
multi-tenant SaaS platforms. The interesting scaling concerns: **live
collaboration** (multiple users editing the same board), **search across
millions of issues**, and **per-tenant isolation**.

## What changes

- **Multi-tenant SaaS**: thousands of organizations, each with many
  projects.
- **Real-time updates**: when teammate moves a task, your screen reflects
  it instantly.
- **Search** is first-class — across description, comments, fields, by
  combinations.
- **Webhooks and integrations** (Slack, GitHub).

## Back-of-envelope

| Quantity | Estimate |
|---|---|
| Tenants | 50K |
| Users | 5M |
| Active users / day | 1M |
| Tasks total | 500M |
| Edit ops / sec | 5K peak |
| Real-time fan-out (connected users) | 100K concurrent |

## High-level design

<pre class="diagram">
                       ┌────────────────────────┐
   client ── WS ─────▶ │ Realtime gateway       │
                       │ (per-board fan-out)    │
                       └────────┬───────────────┘
                                │ events
                                ▼
       ┌──────────────┐    ┌──────────────┐    ┌──────────────┐
       │ Task API     │ ─▶ │ Tasks DB     │ ─▶ │ Kafka        │
       │ (validation, │    │ (sharded by  │CDC │ task-events  │
       │ auth)        │    │  org_id)     │    └──────┬───────┘
       └──────────────┘    └──────────────┘            │
                                               ┌──────┴───────────────────┐
                                               ▼                          ▼
                                       ┌──────────────────┐  ┌──────────────────┐
                                       │ Elasticsearch    │  │ Webhook /        │
                                       │ (full-text +     │  │ integrations     │
                                       │ structured idx)  │  └──────────────────┘
                                       └──────────────────┘
</pre>

## The interesting problems

### Real-time presence and edits

A teammate drags a task from "To Do" to "Doing"; everyone on the same board
sees it within ~200ms. The pattern:

- **WebSocket per active user**, grouped by the board they're viewing.
- The Task API writes the change to SQL, then publishes a `task-moved`
  event to Kafka.
- A **realtime gateway** consumes the event and pushes it to every WebSocket
  in that board's group.
- **Optimistic concurrency** on the task row (`version` column) — two
  simultaneous edits conflict; client retries with the new version.

The LLD's per-board lock pattern survives at the row level (one row, one
version, one writer wins).

### Multi-tenant data isolation

Every row carries `org_id`. Sharding by `org_id` puts each tenant's data on
one shard:

- **Predictable performance** per tenant.
- **Easy "noisy neighbor" controls** (per-tenant rate limits).
- **Sufficient hard isolation** for SaaS until you reach BigCo scale, where
  enterprise tenants get their own shard.

### Search across millions of tasks

The Task API CDC-streams to Elasticsearch:

```text
task created/updated/deleted → CDC → ES updater → ES index (per org)
```

The Search Engine chapter applies almost verbatim. Per-org indexes keep
queries fast and tenant-isolated.

### Webhooks and integrations

GitHub commit referencing `TASK-123` should auto-move the task. The Kafka
event stream is the **public surface**:

- A `task-events` topic; each tenant gets their own consumer-group-style
  routing.
- A **delivery service** handles webhooks (retry with back-off, signed
  payloads, DLQ).

The LLD's "Observer for events" extension is exactly the right vocabulary —
realized as a Kafka consumer rather than an in-process callback.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| WebSocket realtime gateway | Live collaboration UX | Lots of connections to manage |
| Optimistic concurrency on rows | Fast happy path | Client must handle retries |
| Per-org sharding | Tenant isolation; predictable | Mega-tenants need sub-sharding |
| CDC to ES | Search up to date in seconds | Pipeline to monitor |

<div class="revision" markdown="1">

**Revision card — Task Management at scale**

- **WebSocket fan-out per board** for live updates; events from Kafka.
- **Optimistic concurrency** on rows (`version` column) replaces the LLD's
  in-process lock.
- **Shard by `org_id`** for tenant isolation.
- **CDC → Elasticsearch** for full-text + structured search.
- **Webhooks** ride the same Kafka stream; retries + signed payloads + DLQ.

</div>
