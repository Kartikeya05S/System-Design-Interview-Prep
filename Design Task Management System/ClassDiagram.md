# Task Management System - Class Diagram

## UML Class Diagram

```mermaid
classDiagram
    class User {
        -String userId
        -String name
        -String email
        +User(name, email)
        +getUserId() String
        +getName() String
        +getEmail() String
        +setName(name) void
        +setEmail(email) void
    }

    class Task {
        <<enumeration>>
        Priority: LOW, MEDIUM, HIGH, URGENT
        Status: TODO, IN_PROGRESS, IN_REVIEW, DONE
        
        -String taskId
        -String title
        -String description
        -User assignee
        -Status status
        -Priority priority
        -LocalDateTime dueDate
        -LocalDateTime createdAt
        -LocalDateTime updatedAt
        -List~String~ comments
        -List~String~ labels
        
        +Task(title, description)
        +getTaskId() String
        +getTitle() String
        +getDescription() String
        +getAssignee() User
        +getStatus() Status
        +getPriority() Priority
        +getDueDate() LocalDateTime
        +getComments() List~String~
        +getLabels() List~String~
        +setTitle(title) void
        +setDescription(description) void
        +setAssignee(assignee) void
        +setStatus(status) void
        +setPriority(priority) void
        +setDueDate(dueDate) void
        +addComment(comment) void
        +addLabel(label) void
        +removeLabel(label) void
        +isOverdue() boolean
    }

    class TaskList {
        -String listId
        -String name
        -List~Task~ tasks
        -int position
        
        +TaskList(name)
        +getListId() String
        +getName() String
        +getTasks() List~Task~
        +addTask(task) void
        +removeTask(task) void
        +getTaskById(taskId) Task
        +getPosition() int
        +setPosition(position) void
        +getTaskCount() int
    }

    class Board {
        -String boardId
        -String name
        -String description
        -List~TaskList~ lists
        -Map~String, Task~ allTasks
        -List~User~ members
        
        +Board(name)
        +getBoardId() String
        +getName() String
        +getDescription() String
        +getLists() List~TaskList~
        +addList(list) void
        +removeList(list) void
        +getListById(listId) TaskList
        +addTask(task, list) void
        +moveTask(task, fromList, toList) void
        +getTaskById(taskId) Task
        +getAllTasks() List~Task~
        +getMembers() List~User~
        +addMember(user) void
        +removeMember(user) void
    }

    class Project {
        -String projectId
        -String name
        -String description
        -List~Board~ boards
        -List~User~ members
        
        +Project(name)
        +getProjectId() String
        +getName() String
        +getDescription() String
        +getBoards() List~Board~
        +addBoard(board) void
        +removeBoard(board) void
        +getBoardById(boardId) Board
        +getMembers() List~User~
        +addMember(user) void
        +removeMember(user) void
        +getTotalTasks() int
    }

    class TaskManagementService {
        -Map~String, User~ users
        -Map~String, Project~ projects
        -Map~String, Board~ boards
        -Map~String, Task~ allTasks
        
        +TaskManagementService()
        +createUser(name, email) User
        +getUserById(userId) User
        +getAllUsers() List~User~
        +createProject(name) Project
        +getProjectById(projectId) Project
        +createBoard(name, projectId) Board
        +getBoardById(boardId) Board
        +createList(name, boardId) TaskList
        +createTask(title, description, boardId, listId) Task
        +getTaskById(taskId) Task
        +updateTaskStatus(taskId, status) void
        +assignTask(taskId, userId) void
        +setTaskPriority(taskId, priority) void
        +setTaskDueDate(taskId, dueDate) void
        +addCommentToTask(taskId, comment) void
        +moveTask(taskId, fromListId, toListId, boardId) void
        +searchTasksByTitle(keyword) List~Task~
        +getTasksByAssignee(userId) List~Task~
        +getTasksByStatus(status) List~Task~
        +getTasksByPriority(priority) List~Task~
        +getOverdueTasks() List~Task~
        +getTasksByLabel(label) List~Task~
    }

    %% Relationships
    Task "0..1" --> "1" User : assigned to
    TaskList "1" *-- "0..*" Task : contains
    Board "1" *-- "0..*" TaskList : contains
    Board "0..*" --> "0..*" User : has members
    Board "1" *-- "0..*" Task : manages
    Project "1" *-- "0..*" Board : contains
    Project "0..*" --> "0..*" User : has members
    TaskManagementService "1" --> "0..*" User : manages
    TaskManagementService "1" --> "0..*" Project : manages
    TaskManagementService "1" --> "0..*" Board : manages
    TaskManagementService "1" --> "0..*" Task : manages
```

## Relationships Explanation

### Composition (◆ filled diamond)
- **Project → Board**: A project owns boards. If project is deleted, boards are deleted.
- **Board → TaskList**: A board owns lists. If board is deleted, lists are deleted.
- **TaskList → Task**: A list contains tasks. Tasks belong to lists.

### Association (→)
- **Task → User**: A task can be assigned to a user (0..1 to 1).
- **Board → User**: A board has members (many-to-many).
- **Project → User**: A project has members (many-to-many).
- **TaskManagementService → All Entities**: The service manages all entities.

## Hierarchy

```
Project (Top Level - Workspace)
  └── Board (Mid Level - Kanban Board)
       └── TaskList (Column - To Do, In Progress, Done)
            └── Task (Individual Work Item)
                 └── User (Assignee)
```

## Cardinality

- **Project to Board**: 1 to 0..* (One project has many boards)
- **Board to TaskList**: 1 to 0..* (One board has many lists)
- **TaskList to Task**: 1 to 0..* (One list has many tasks)
- **Task to User**: 0..1 to 1 (Task may be assigned to one user)
- **Board to User**: 0..* to 0..* (Many-to-many members)
- **Project to User**: 0..* to 0..* (Many-to-many members)

## Key Design Patterns

1. **Service Layer Pattern**: TaskManagementService encapsulates all business logic
2. **Composition Pattern**: Strong ownership relationships (Project→Board→List→Task)
3. **Repository Pattern**: Service maintains HashMaps for quick lookups
4. **Enum Pattern**: Status and Priority use enums for type safety

---

## Visual Association Diagram

### ASCII Art Representation

```
                    ┌─────────────────────────────────────────────────┐
                    │     TaskManagementService                       │
                    │  (Manages all entities)                         │
                    └───────────┬─────────────────────────────────────┘
                                │
                ┌───────────────┼───────────────┐
                │               │               │
                ▼               ▼               ▼
        ┌───────────┐   ┌───────────┐   ┌───────────┐
        │   User    │   │  Project  │   │   Board   │
        └─────┬─────┘   └─────┬─────┘   └─────┬─────┘
              │               │               │
              │               │               ├─────────────────┐
              │               │               │                 │
              │               │               ▼                 ▼
              │               │       ┌───────────┐     ┌───────────┐
              │               │       │ TaskList  │     │   User    │
              │               │       └─────┬─────┘     │ (members) │
              │               │             │           └───────────┘
              │               │             │
              │               │             ▼
              │               │       ┌───────────┐
              │               │       │   Task    │
              │               │       └─────┬─────┘
              │               │             │
              │               │             │ assigned to
              │               │             ▼
              │               │       ┌───────────┐
              │               └──────►│   User    │
              │                       │ (assignee)│
              │                       └───────────┘
              │
              │ members
              ▼
      ┌───────────┐
      │  Project  │
      │ (members) │
      └───────────┘


LEGEND:
═══════════════════════════════════════════════════════
◆ = Composition (owns/has strong ownership)
→ = Association (uses/references)
◇ = Many-to-many relationship
═══════════════════════════════════════════════════════
```

### Detailed Relationship Diagram

```mermaid
erDiagram
    TaskManagementService ||--o{ User : manages
    TaskManagementService ||--o{ Project : manages
    TaskManagementService ||--o{ Board : manages
    TaskManagementService ||--o{ Task : manages
    
    Project ||--o{ Board : "contains (composition)"
    Project }o--o{ User : "has members (association)"
    
    Board ||--o{ TaskList : "contains (composition)"
    Board }o--o{ User : "has members (association)"
    Board ||--o{ Task : "manages (aggregation)"
    
    TaskList ||--o{ Task : "contains (composition)"
    
    Task }o--|| User : "assigned to (association)"
    
    Task {
        string taskId PK
        string title
        string description
        string userId FK "assigned to"
        enum status
        enum priority
        datetime dueDate
        datetime createdAt
        datetime updatedAt
    }
    
    User {
        string userId PK
        string name
        string email
    }
    
    TaskList {
        string listId PK
        string name
        string boardId FK
        int position
    }
    
    Board {
        string boardId PK
        string name
        string projectId FK
        string description
    }
    
    Project {
        string projectId PK
        string name
        string description
    }
    
    TaskManagementService {
        Map users
        Map projects
        Map boards
        Map allTasks
    }
```

### Association Types Explained

#### 1. Composition (Strong Ownership) ◆
```
Project ◆── Board ◆── TaskList ◆── Task
```
- **Lifecycle**: Parent owns child, if parent is deleted, child is deleted
- **Examples**:
  - Project **owns** Boards
  - Board **owns** TaskLists
  - TaskList **owns** Tasks

#### 2. Association (Uses/References) →
```
Task → User (assignee)
Board → User (members)
Project → User (members)
TaskManagementService → All Entities
```
- **Lifecycle**: Independent existence, just references
- **Examples**:
  - Task **assigned to** User
  - Board **has** User members
  - Project **has** User members

#### 3. Aggregation (Weak Ownership) ◇
```
Board ◇── Task (via allTasks map)
```
- **Lifecycle**: Child can exist without parent
- **Example**: Board **manages** Tasks (but tasks also belong to TaskList)

### Cardinality Mapping

```
One-to-Many (1 to *):
  Project ──1─────*──► Board
  Board ──1─────*──► TaskList
  TaskList ──1─────*──► Task

Many-to-Many (* to *):
  Board ──*─────*──► User (members)
  Project ──*─────*──► User (members)

Zero-or-One to One (0..1 to 1):
  Task ──0..1─────1──► User (assignee)

One to Many (Service to Entities):
  TaskManagementService ──1─────*──► User
  TaskManagementService ──1─────*──► Project
  TaskManagementService ──1─────*──► Board
  TaskManagementService ──1─────*──► Task
```

### Visual Flow Diagram

```
┌─────────────────────────────────────────────────────────┐
│                  HIERARCHICAL STRUCTURE                  │
└─────────────────────────────────────────────────────────┘

Level 1: Project (Workspace)
    │
    ├─◆─► Board 1
    │       │
    │       ├─◆─► TaskList 1 (To Do)
    │       │       │
    │       │       ├─◆─► Task 1 ──► User (assignee)
    │       │       └─◆─► Task 2 ──► User (assignee)
    │       │
    │       ├─◆─► TaskList 2 (In Progress)
    │       │       └─◆─► Task 3 ──► User (assignee)
    │       │
    │       └─◆─► TaskList 3 (Done)
    │               └─◆─► Task 4 ──► User (assignee)
    │
    ├─◆─► Board 2
    │       └─◆─► TaskList 4
    │
    └─◆─► Board 3

Member Relationships:
    Project ◇─► User (members)
    Board ◇─► User (members)

Service Relationships:
    TaskManagementService ──► Project
    TaskManagementService ──► Board
    TaskManagementService ──► Task
    TaskManagementService ──► User
```

### Association Summary Table

| Relationship | Type | Cardinality | Description |
|--------------|------|-------------|-------------|
| Project → Board | Composition | 1 to * | Project owns boards |
| Board → TaskList | Composition | 1 to * | Board owns lists |
| TaskList → Task | Composition | 1 to * | List owns tasks |
| Task → User | Association | 0..1 to 1 | Task assigned to user |
| Board → User | Association | * to * | Board has members |
| Project → User | Association | * to * | Project has members |
| TaskManagementService → User | Association | 1 to * | Service manages users |
| TaskManagementService → Project | Association | 1 to * | Service manages projects |
| TaskManagementService → Board | Association | 1 to * | Service manages boards |
| TaskManagementService → Task | Association | 1 to * | Service manages tasks |

