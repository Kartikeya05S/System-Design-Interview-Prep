package task_management;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * TaskManagementService provides the main service layer for task management.
 * Handles CRUD operations, search, filtering, and business logic.
 */
class TaskManagementService {
    private Map<String, User> users;
    private Map<String, Project> projects;
    private Map<String, Board> boards;
    private Map<String, Task> allTasks;
    
    public TaskManagementService() {
        this.users = new HashMap<>();
        this.projects = new HashMap<>();
        this.boards = new HashMap<>();
        this.allTasks = new HashMap<>();
    }
    
    // User Management
    public User createUser(String name, String email) {
        User user = new User(name, email);
        users.put(user.getUserId(), user);
        return user;
    }
    
    public User getUserById(String userId) {
        return users.get(userId);
    }
    
    public List<User> getAllUsers() {
        return new ArrayList<>(users.values());
    }
    
    // Project Management
    public Project createProject(String name) {
        Project project = new Project(name);
        projects.put(project.getProjectId(), project);
        return project;
    }
    
    public Project getProjectById(String projectId) {
        return projects.get(projectId);
    }
    
    // Board Management
    public Board createBoard(String name, String projectId) {
        Board board = new Board(name);
        boards.put(board.getBoardId(), board);
        
        if (projectId != null) {
            Project project = projects.get(projectId);
            if (project != null) {
                project.addBoard(board);
            }
        }
        return board;
    }
    
    public Board getBoardById(String boardId) {
        return boards.get(boardId);
    }
    
    // TaskList Management
    public TaskList createList(String name, String boardId) {
        Board board = boards.get(boardId);
        if (board == null) return null;
        
        TaskList list = new TaskList(name);
        board.addList(list);
        return list;
    }
    
    // Task Management
    public Task createTask(String title, String description, String boardId, String listId) {
        Board board = boards.get(boardId);
        if (board == null) return null;
        
        TaskList list = board.getListById(listId);
        if (list == null) return null;
        
        Task task = new Task(title, description);
        board.addTask(task, list);
        allTasks.put(task.getTaskId(), task);
        return task;
    }
    
    public Task getTaskById(String taskId) {
        return allTasks.get(taskId);
    }
    
    public void updateTaskStatus(String taskId, Task.Status status) {
        Task task = allTasks.get(taskId);
        if (task != null) {
            task.setStatus(status);
        }
    }
    
    public void assignTask(String taskId, String userId) {
        Task task = allTasks.get(taskId);
        User user = users.get(userId);
        if (task != null && user != null) {
            task.setAssignee(user);
        }
    }
    
    public void setTaskPriority(String taskId, Task.Priority priority) {
        Task task = allTasks.get(taskId);
        if (task != null) {
            task.setPriority(priority);
        }
    }
    
    public void setTaskDueDate(String taskId, LocalDateTime dueDate) {
        Task task = allTasks.get(taskId);
        if (task != null) {
            task.setDueDate(dueDate);
        }
    }
    
    public void addCommentToTask(String taskId, String comment) {
        Task task = allTasks.get(taskId);
        if (task != null) {
            task.addComment(comment);
        }
    }
    
    public void moveTask(String taskId, String fromListId, String toListId, String boardId) {
        Board board = boards.get(boardId);
        if (board == null) return;
        
        Task task = allTasks.get(taskId);
        TaskList fromList = board.getListById(fromListId);
        TaskList toList = board.getListById(toListId);
        
        if (task != null && fromList != null && toList != null) {
            board.moveTask(task, fromList, toList);
        }
    }
    
    // Search and Filter
    public List<Task> searchTasksByTitle(String keyword) {
        return allTasks.values().stream()
                      .filter(task -> task.getTitle().toLowerCase().contains(keyword.toLowerCase()))
                      .collect(Collectors.toList());
    }
    
    public List<Task> getTasksByAssignee(String userId) {
        return allTasks.values().stream()
                      .filter(task -> task.getAssignee() != null && 
                                     task.getAssignee().getUserId().equals(userId))
                      .collect(Collectors.toList());
    }
    
    public List<Task> getTasksByStatus(Task.Status status) {
        return allTasks.values().stream()
                      .filter(task -> task.getStatus() == status)
                      .collect(Collectors.toList());
    }
    
    public List<Task> getTasksByPriority(Task.Priority priority) {
        return allTasks.values().stream()
                      .filter(task -> task.getPriority() == priority)
                      .collect(Collectors.toList());
    }
    
    public List<Task> getOverdueTasks() {
        return allTasks.values().stream()
                      .filter(Task::isOverdue)
                      .collect(Collectors.toList());
    }
    
    public List<Task> getTasksByLabel(String label) {
        return allTasks.values().stream()
                      .filter(task -> task.getLabels().contains(label))
                      .collect(Collectors.toList());
    }
}

