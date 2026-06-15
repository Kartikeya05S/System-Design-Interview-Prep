<div class="title-page">
<div class="title">Task Management System</div>
<div class="subtitle">A Complete System Design — LLD + Scaling to Real-Time Collaboration</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

Think Trello / Jira / Asana in miniature. Task Management is the
only chapter where there's **no signature design pattern** — and
that's the point. Not every design needs a pattern; sometimes the
interview win is **a well-modelled domain** with crisp CRUD.

# Part I — The Problem

## Chapter 1 — What a task manager does

```text
Users → Projects → Boards → TaskLists → Tasks
```

A user creates a project; a project has boards; each board has
lists (To Do / Doing / Done); each list has tasks.

Operations: create, move between lists, assign, set priority,
add comment, due date, labels.

## Chapter 2 — Requirements

### Functional
- Users, Projects, Boards, TaskLists, Tasks.
- Task fields: title, description, status, priority, assignee,
  due date, labels, comments.
- Move tasks between lists on a board.
- Search by title; filter by status, priority, label, assignee,
  overdue.

### Non-functional
- Clean domain modeling.
- Multi-user concurrent edits (covered at scale).

### Out of scope
- Workflows / automations.
- Permissions / multi-tenant.
- Sprints / cycles (Jira-specific).

## Chapter 3 — One sentence

> *"A clean service-layer CRUD over Project → Board → List →
> Task with intent-named verbs; no signature pattern by design,
> but Observer / Command-Memento mentioned as natural
> extensions."*

# Part II — Low-Level Design

## Chapter 4 — The domain model

```text
   User                  Project                  Board
    │                      │                       │
    │ assignee             │ has many             │ has many
    ▼                      ▼                       ▼
   Task ◀────────── TaskList ◀──────── Board (on a project)
                       (column)
```

| Class | Role |
|---|---|
| User | Member |
| Project | Top-level container; owns Boards |
| Board | Workspace; columns inside; owns TaskLists |
| TaskList | One column ("To Do", "Doing", "Done"); owns ordered Tasks |
| Task | The unit of work |
| TaskManagementService | Facade for user-intent operations |

## Chapter 5 — The service surface

```java
// Setup
User      createUser(String name, String email);
Project   createProject(String name);
Board     createBoard(String name, String projectId);
TaskList  createList(String name, String boardId);

// Task lifecycle
Task createTask(String title, String desc, String boardId, String listId);
void updateTaskStatus(String taskId, Status status);
void assignTask(String taskId, String userId);
void setTaskPriority(String taskId, Priority priority);
void setTaskDueDate(String taskId, LocalDateTime due);
void addCommentToTask(String taskId, String comment);
void moveTask(String taskId, String fromListId, String toListId, String boardId);

// Queries
List<Task> searchTasksByTitle(String keyword);
List<Task> getTasksByAssignee(String userId);
List<Task> getTasksByStatus(Status status);
List<Task> getOverdueTasks();
List<Task> getTasksByLabel(String label);
```

**Each verb is what a user would *do*.** The service hides joins.
That's the shape interviewers reward.

## Chapter 6 — Why "no pattern" is fine

The CRUD doesn't change algorithm at runtime, doesn't have modal
behavior, doesn't fan out events to many subscribers — so
**Strategy / State / Observer would all be ceremony**.

If you want a signature pattern to talk about, two natural
extensions:
- **Observer**: real Jira fires events on changes (notifications,
  audit log).
- **Command + Memento (undo/redo)**: each Task mutation as a
  Command remembering its inverse.

**Honest LLD answer**: name them as extensions; don't pre-build them.

## Chapter 7 — Concurrency

Boards are **shared by multiple users editing simultaneously**.
Minimum needed:

```java
public synchronized void moveTask(String taskId, String fromListId,
                                  String toListId, String boardId) {
    Board board = boards.get(boardId);
    if (board == null) return;
    TaskList from = board.getListById(fromListId);
    TaskList to = board.getListById(toListId);
    if (from == null || to == null) return;
    Task task = allTasks.get(taskId);
    if (task == null) return;
    board.moveTask(task, from, to);
}
```

`moveTask(fromList, toList)` must be atomic — remove from one,
add to the other in one critical section.

For real products: **optimistic concurrency** (`version` per task;
client retries on conflict) — better UX than hard locks.

## Chapter 8 — Search and filters

Simple correct version is linear stream filter:

```java
public List<Task> getOverdueTasks() {
    return allTasks.values().stream()
        .filter(Task::isOverdue)
        .collect(Collectors.toList());
}
```

For real products: per-board indexes (assignee → tasks, label →
tasks); search service for full-text. **For LLD, the stream is
right**; reach for indexes when the interviewer pushes on scale.

## Chapter 9 — Tests

| Scenario | Assertion |
|---|---|
| Create project → board → list → task | Hierarchy intact |
| Move task | Removed from old list; added to new |
| Filter overdue | Only tasks past dueDate |
| Search by title | Case-insensitive matches |
| Two simultaneous moves | No corruption; both applied or one rejected |

## Chapter 10 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Plain CRUD service | Reads like the domain | Lacks signature pattern |
| Per-board lock | Simple, correct | Real product wants optimistic |
| Stream filters | Easy for LLD | O(N) per query; needs indexes at scale |

# Part III — Scaling to Real-Time Collaboration

## Chapter 11 — From single-process to Jira/Linear

The LLD is single-process CRUD. Jira / Linear / Asana are
real-time multi-tenant SaaS.

### 11.1 Architecture

```text
                       ┌────────────────────────┐
   client ── WS ─────▶ │ Realtime gateway       │
                       │ (per-board fan-out)    │
                       └────────┬───────────────┘
                                │ events
                                ▼
       ┌──────────────┐    ┌──────────────┐    ┌──────────────┐
       │ Task API     │ ─▶ │ Tasks DB     │ ─▶ │ Kafka        │
       │ (auth)       │    │ (sharded by  │CDC │ task-events  │
       └──────────────┘    │  org_id)     │    └──────┬───────┘
                            └──────────────┘            │
                                               ┌──────┴───────────┐
                                               ▼                  ▼
                                       ┌──────────────┐  ┌──────────────┐
                                       │ Elasticsearch│  │ Webhooks /   │
                                       │ (CDC-fed)    │  │ Integrations │
                                       └──────────────┘  └──────────────┘
```

### 11.2 The interesting problems

**Real-time presence and edits.** Teammate drags a task; everyone
on the same board sees it within 200ms. WebSocket per active
user, grouped by board. The task API writes to SQL, then publishes
`task-moved` event to Kafka; realtime gateway consumes and pushes
to WebSockets in that board's group.

**Optimistic concurrency** on the task row (`version` column) —
two simultaneous edits conflict; client retries with new version.
The LLD's per-board lock pattern survives at the row level.

**Multi-tenant isolation.** Every row carries `org_id`; sharding
by `org_id` puts each tenant on one shard.

**Search across millions of tasks.** Task API CDC-streams to
Elasticsearch (per-org index). The LLD's `searchTasksByTitle`
becomes an ES query.

**Webhooks.** GitHub commit referencing `TASK-123` should
auto-move the task. The Kafka event stream is the **public
surface**. The LLD's "Observer for events" extension is realized
as a Kafka consumer.

## Chapter 12 — Wrap-up

**What survives**: the entity hierarchy + service surface. The
LLD's per-board lock becomes row-level optimistic concurrency;
the service emits events that fan out to WebSockets, ES, and
webhooks.

## Chapter 13 — Revision card

<div class="revision" markdown="1">

**Revision card — Task Management**

**LLD**
- **Composition over patterns**: Project → Boards → Lists →
  Tasks; service exposes intent verbs.
- **Not every design needs a signature pattern** — defend "plain
  OOP" by naming Observer / Command-Memento as future
  extensions.
- **Per-board synchronization** for multi-step ops; for real UX,
  optimistic version-based concurrency.
- Filters via stream `filter`; indexes as scale extension.

**Scale-up**
- **WebSocket gateways** for live collaboration.
- **Sharded by `org_id`** for multi-tenancy.
- **Optimistic concurrency** with `version` column.
- **CDC → Elasticsearch** for search.
- **Kafka → webhooks** for integrations.

**Hard part**: there isn't a single clever one — the win is
disciplined domain modeling.

</div>

## Chapter 14 — Elevator pitch

> *"Project → Board → List → Task hierarchy with a service
> exposing intent-named verbs (`moveTask`, `assignTask`, etc.);
> no signature pattern by design, but Observer and
> Command-Memento are natural extensions. At scale: WebSocket
> gateways for real-time collaboration; sharded SQL by
> `org_id`; optimistic concurrency via row version; CDC to
> Elasticsearch for search; Kafka stream for webhooks."*
