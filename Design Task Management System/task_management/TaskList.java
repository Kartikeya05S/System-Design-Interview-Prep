package task_management;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * TaskList represents a list/column in a board (like "To Do", "In Progress", "Done").
 * Similar to lists in Trello or sections in Asana.
 */
class TaskList {
    private String listId;
    private String name;
    private List<Task> tasks;
    private int position; // Order in the board
    
    public TaskList(String name) {
        this.listId = UUID.randomUUID().toString();
        this.name = name;
        this.tasks = new ArrayList<>();
        this.position = 0;
    }
    
    public String getListId() {
        return listId;
    }
    
    public String getName() {
        return name;
    }
    
    public void setName(String name) {
        this.name = name;
    }
    
    public List<Task> getTasks() {
        return new ArrayList<>(tasks);
    }
    
    public void addTask(Task task) {
        if (task != null && !tasks.contains(task)) {
            tasks.add(task);
        }
    }
    
    public void removeTask(Task task) {
        tasks.remove(task);
    }
    
    public Task getTaskById(String taskId) {
        return tasks.stream()
                   .filter(t -> t.getTaskId().equals(taskId))
                   .findFirst()
                   .orElse(null);
    }
    
    public int getPosition() {
        return position;
    }
    
    public void setPosition(int position) {
        this.position = position;
    }
    
    public int getTaskCount() {
        return tasks.size();
    }
    
    @Override
    public String toString() {
        return "TaskList{id='" + listId + "', name='" + name + "', tasks=" + tasks.size() + "}";
    }
}

