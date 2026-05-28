# Task Management System

Think Trello / Jira / Asana in miniature. Task Management is the only chapter
in Part I that's a **clean service layer** with no signature design pattern —
and that's the point. Not every design needs a pattern; sometimes the
interview win is **a well-modelled domain** with crisp CRUD.

## Requirements

- **Users**, **Projects**, **Boards**, **TaskLists**, **Tasks**.
- A Task has: title, description, **status** (TODO / IN_PROGRESS / DONE),
  **priority** (LOW / MED / HIGH), **assignee**, **due date**, **labels**,
  **comments**.
- Move a Task between TaskLists on a Board (the "drag-and-drop" between
  columns).
- Search Tasks by title; filter by status, priority, label, assignee,
  overdue.

## The hard part

There isn't a clever algorithm here. The wins are:

1. **Clean entities with clear ownership** (`Project` owns `Boards` owns
   `TaskLists` owns `Tasks`).
2. **Clear API on the service** — not a dump of getters but verbs that
   represent user intent (`moveTask`, `assignTask`, `setDueDate`).
3. **Concurrency-aware once we recognize a shared board.**

## Domain model

```text
   User                  Project                  Board
    │                      │                       │
    │ assignee             │ has many             │ has many
    ▼                      ▼                       ▼
   Task ◀────────── TaskList ◀──────── Board       (on a project)
                       (column)
```

| Class | Role |
|---|---|
| `User` | Member. |
| `Project` | Top-level container. Owns Boards. |
| `Board` | A workspace; columns inside. Owns TaskLists. |
| `TaskList` | One column ("To Do", "Doing", "Done"). Owns ordered Tasks. |
| `Task` | The unit of work. |
| `TaskManagementService` | Facade for user-intent operations. |

## Service API (what the verbs say)

```java
// Setup
User      createUser(name, email);
Project   createProject(name);
Board     createBoard(name, projectId);
TaskList  createList(name, boardId);

// Task lifecycle
Task createTask(title, desc, boardId, listId);
void updateTaskStatus(taskId, Status);
void assignTask(taskId, userId);
void setTaskPriority(taskId, Priority);
void setTaskDueDate(taskId, dueDate);
void addCommentToTask(taskId, comment);
void moveTask(taskId, fromListId, toListId, boardId);

// Queries
List<Task> searchTasksByTitle(keyword);
List<Task> getTasksByAssignee(userId);
List<Task> getTasksByStatus(Status);
List<Task> getOverdueTasks();
```

Each verb is what a user would *do*; the service hides the joins. That's the
shape interviewers reward.

## Why "no pattern" is fine

The CRUD doesn't change algorithm at runtime, doesn't have modal behavior,
doesn't need to fan out events to many subscribers — so **Strategy, State,
Observer would all be ceremony**. Plain composition + clean methods are the
answer.

If you wanted a single signature pattern to talk about, two natural ones:

- **Observer**: real Jira fires events on changes (notifications, audit
  log). That's a single extension point waiting to be added when the need
  arrives.
- **Command + Memento (undo/redo)**: every Task mutation as a Command that
  remembers its inverse. Real boards support undo; mention it.

The honest LLD answer: name them as extensions, don't pre-build them.

## Concurrency

Boards are **shared by multiple users editing simultaneously**. The minimum
needed to be correct:

- `moveTask(fromList, toList)` must be atomic — remove from one list, add
  to the other in one critical section.
- `updateTaskStatus` is a single-field write; consider it atomic when the
  task is final-mutable but be aware of write-write races (last writer wins).

A pragmatic approach: each `Board` has its own intrinsic lock; multi-step
operations on a board synchronize on the board. For cross-board operations
(rare), document the lock order to avoid deadlock.

For a real product you'd also want:

- **Optimistic concurrency** (`version` per task; client retries on
  conflict) — better UX than a hard lock.
- **Real-time fan-out** to other clients viewing the same board (WebSocket).

## Search and filters

The simplest correct version is a linear stream filter:

```java
public List<Task> getOverdueTasks() {
    return allTasks.values().stream()
            .filter(Task::isOverdue)
            .collect(Collectors.toList());
}
```

For a real product with thousands of tasks per board, you'd add:

- Per-board indexes (assignee → tasks, label → tasks).
- A search service backed by an inverted index (see the Search Engine
  chapter) for title/description full-text.

For LLD, the stream version is the right answer — it shows you can write
filters; you reach for indexes when the interviewer pushes on scale.

## What it deliberately doesn't have

- Workflows / automations ("when status changes to DONE, post to Slack").
- Multi-tenant org permissions.
- Sprints / backlogs / cycles (Jira-specific).

All mentionable, none required.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Plain CRUD service | Reads like the domain | Lacks a signature pattern to "showcase" |
| Per-board lock | Simple, correct | Real product wants optimistic concurrency |
| Stream filters for queries | Easy to read; readable for LLD | O(N) per query; production needs indexes |

<div class="revision" markdown="1">

**Revision card — Task Management**

- **Composition over patterns**: Project → Boards → Lists → Tasks; service
  exposes intent verbs.
- **Not every design needs a signature pattern.** Defend "plain OOP" by
  naming Observer / Command-Memento as future extensions.
- **Per-board synchronization** for multi-step ops (e.g. `moveTask`); for
  real UX, prefer optimistic version-based concurrency.
- Filters as stream `filter`; indexes as a scale extension.

</div>
