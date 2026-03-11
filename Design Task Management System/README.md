# Task Management System - Low Level Design

## Overview
This is a Low Level Design (LLD) implementation of a Task Management System similar to **Trello**, **Asana**, and **ClickUp**. The system supports project management, task organization, user assignments, and collaboration features.

## System Architecture

### Core Components

1. **User.java** - Represents users in the system
2. **Task.java** - Represents individual tasks/todos
3. **TaskList.java** - Represents lists/columns (e.g., "To Do", "In Progress")
4. **Board.java** - Represents boards containing multiple lists
5. **Project.java** - Represents projects containing multiple boards
6. **TaskManagementService.java** - Main service layer with business logic
7. **TaskManagementDemo.java** - Demonstration of the system

## Component Details

### 1. User
- **Properties**: userId, name, email
- **Purpose**: Represents team members who can be assigned tasks

### 2. Task
- **Properties**:
  - Basic: taskId, title, description
  - Assignment: assignee (User)
  - Status: TODO, IN_PROGRESS, IN_REVIEW, DONE
  - Priority: LOW, MEDIUM, HIGH, URGENT
  - Dates: dueDate, createdAt, updatedAt
  - Collaboration: comments, labels
- **Features**:
  - Track task lifecycle
  - Assign to users
  - Set priorities and due dates
  - Add comments and labels
  - Check if overdue

### 3. TaskList
- **Properties**: listId, name, tasks, position
- **Purpose**: Organize tasks in columns (like Trello lists)
- **Example**: "To Do", "In Progress", "Done"

### 4. Board
- **Properties**: boardId, name, description, lists, members
- **Purpose**: Container for multiple lists and tasks
- **Features**:
  - Add/remove lists
  - Move tasks between lists
  - Manage board members
  - Quick task lookup

### 5. Project
- **Properties**: projectId, name, description, boards, members
- **Purpose**: High-level container for multiple boards
- **Features**:
  - Organize multiple boards
  - Manage project members
  - Track total tasks across boards

### 6. TaskManagementService
- **User Management**: Create, retrieve users
- **Project Management**: Create, retrieve projects
- **Board Management**: Create boards, add to projects
- **Task Management**: 
  - Create, update, delete tasks
  - Assign tasks to users
  - Update status, priority, due dates
  - Add comments
  - Move tasks between lists
- **Search & Filter**:
  - Search by title
  - Filter by assignee, status, priority
  - Find overdue tasks
  - Filter by labels

## Key Features

### ✅ Task Management
- Create, read, update, delete tasks
- Assign tasks to team members
- Set priorities (LOW, MEDIUM, HIGH, URGENT)
- Set due dates
- Track status (TODO, IN_PROGRESS, IN_REVIEW, DONE)

### ✅ Organization
- Organize tasks in lists/columns
- Group lists in boards
- Group boards in projects
- Hierarchical structure: Project → Board → List → Task

### ✅ Collaboration
- Add comments to tasks
- Assign tasks to users
- Add labels/tags
- Track task history (createdAt, updatedAt)

### ✅ Search & Filter
- Search tasks by title
- Filter by assignee
- Filter by status
- Filter by priority
- Find overdue tasks
- Filter by labels

## Data Structure Hierarchy

```
Project
  └── Board
       └── TaskList (To Do, In Progress, Done)
            └── Task
                 ├── Assignee (User)
                 ├── Status
                 ├── Priority
                 ├── Due Date
                 ├── Comments
                 └── Labels
```

## Example Usage

```java
// Create service
TaskManagementService service = new TaskManagementService();

// Create users
User alice = service.createUser("Alice", "alice@example.com");

// Create project
Project project = service.createProject("Website Redesign");

// Create board
Board board = service.createBoard("Development", project.getProjectId());

// Create lists
TaskList todoList = service.createList("To Do", board.getBoardId());

// Create task
Task task = service.createTask("Design Homepage", "Create new design", 
                               board.getBoardId(), todoList.getListId());

// Assign task
service.assignTask(task.getTaskId(), alice.getUserId());

// Set priority
service.setTaskPriority(task.getTaskId(), Task.Priority.HIGH);

// Move task
service.moveTask(task.getTaskId(), todoList.getListId(), 
                inProgressList.getListId(), board.getBoardId());
```

## Time Complexity

| Operation | Time Complexity |
|-----------|----------------|
| Create Task | O(1) |
| Get Task by ID | O(1) |
| Search by Title | O(n) where n = total tasks |
| Filter by Assignee | O(n) |
| Move Task | O(1) |
| Add Comment | O(1) |

## Space Complexity

- **Storage**: O(n) where n = number of tasks
- Each task stores: title, description, assignee reference, status, priority, dates, comments, labels

## How to Run

```bash
# Compile all Java files
javac *.java

# Run the demo
java TaskManagementDemo
```

## Design Patterns Used

1. **Service Layer Pattern**: TaskManagementService encapsulates business logic
2. **Composition**: Project contains Boards, Boards contain Lists, Lists contain Tasks
3. **Enum Pattern**: Status and Priority use enums for type safety
4. **Repository Pattern**: Service maintains maps for quick lookups

## Future Enhancements

1. **Persistence**: Store data in database (PostgreSQL, MongoDB)
2. **Authentication**: User login and authorization
3. **Notifications**: Email/SMS alerts for assignments and due dates
4. **Activity Log**: Track all changes to tasks
5. **File Attachments**: Attach files to tasks
6. **Sub-tasks**: Break down tasks into smaller sub-tasks
7. **Dependencies**: Link tasks that depend on each other
8. **Time Tracking**: Track time spent on tasks
9. **Reporting**: Generate reports and analytics
10. **API**: REST API for frontend integration
11. **Real-time Updates**: WebSocket for live collaboration
12. **Templates**: Pre-defined board/list templates

## Comparison with Real Systems

### Similar to Trello:
- Board → List → Card structure
- Drag and drop task movement
- Labels and comments

### Similar to Asana:
- Project organization
- Task assignments
- Due dates and priorities
- Status tracking

### Similar to ClickUp:
- Hierarchical structure (Project → Board → List → Task)
- Multiple views (list, board)
- Task properties (priority, status, assignee)
- Search and filtering



