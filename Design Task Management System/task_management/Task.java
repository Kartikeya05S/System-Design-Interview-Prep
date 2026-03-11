package task_management;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Task class represents a task/todo item in the system.
 * Similar to cards in Trello or tasks in Asana/ClickUp.
 */
class Task {
    public enum Priority {
        LOW, MEDIUM, HIGH, URGENT
    }
    
    public enum Status {
        TODO, IN_PROGRESS, IN_REVIEW, DONE
    }
    
    private String taskId;
    private String title;
    private String description;
    private User assignee;
    private Status status;
    private Priority priority;
    private LocalDateTime dueDate;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    private List<String> comments;
    private List<String> labels;
    
    public Task(String title, String description) {
        this.taskId = UUID.randomUUID().toString();
        this.title = title;
        this.description = description;
        this.status = Status.TODO;
        this.priority = Priority.MEDIUM;
        this.assignee = null;
        this.dueDate = null;
        this.createdAt = LocalDateTime.now();
        this.updatedAt = LocalDateTime.now();
        this.comments = new ArrayList<>();
        this.labels = new ArrayList<>();
    }
    
    // Getters
    public String getTaskId() {
        return taskId;
    }
    
    public String getTitle() {
        return title;
    }
    
    public String getDescription() {
        return description;
    }
    
    public User getAssignee() {
        return assignee;
    }
    
    public Status getStatus() {
        return status;
    }
    
    public Priority getPriority() {
        return priority;
    }
    
    public LocalDateTime getDueDate() {
        return dueDate;
    }
    
    public List<String> getComments() {
        return new ArrayList<>(comments);
    }
    
    public List<String> getLabels() {
        return new ArrayList<>(labels);
    }
    
    // Setters
    public void setTitle(String title) {
        this.title = title;
        this.updatedAt = LocalDateTime.now();
    }
    
    public void setDescription(String description) {
        this.description = description;
        this.updatedAt = LocalDateTime.now();
    }
    
    public void setAssignee(User assignee) {
        this.assignee = assignee;
        this.updatedAt = LocalDateTime.now();
    }
    
    public void setStatus(Status status) {
        this.status = status;
        this.updatedAt = LocalDateTime.now();
    }
    
    public void setPriority(Priority priority) {
        this.priority = priority;
        this.updatedAt = LocalDateTime.now();
    }
    
    public void setDueDate(LocalDateTime dueDate) {
        this.dueDate = dueDate;
        this.updatedAt = LocalDateTime.now();
    }
    
    public void addComment(String comment) {
        this.comments.add(comment);
        this.updatedAt = LocalDateTime.now();
    }
    
    public void addLabel(String label) {
        if (!this.labels.contains(label)) {
            this.labels.add(label);
            this.updatedAt = LocalDateTime.now();
        }
    }
    
    public void removeLabel(String label) {
        this.labels.remove(label);
        this.updatedAt = LocalDateTime.now();
    }
    
    public boolean isOverdue() {
        return dueDate != null && LocalDateTime.now().isAfter(dueDate) && status != Status.DONE;
    }
    
    @Override
    public String toString() {
        return "Task{id='" + taskId + "', title='" + title + "', status=" + status + 
               ", priority=" + priority + ", assignee=" + (assignee != null ? assignee.getName() : "Unassigned") + "}";
    }
}

