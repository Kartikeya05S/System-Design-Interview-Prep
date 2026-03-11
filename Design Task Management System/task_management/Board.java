package task_management;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Board represents a board that contains multiple lists.
 * Similar to boards in Trello or projects in Asana/ClickUp.
 */
class Board {
    private String boardId;
    private String name;
    private String description;
    private List<TaskList> lists;
    private Map<String, Task> allTasks; // Quick lookup by taskId
    private List<User> members;
    
    public Board(String name) {
        this.boardId = UUID.randomUUID().toString();
        this.name = name;
        this.description = "";
        this.lists = new ArrayList<>();
        this.allTasks = new HashMap<>();
        this.members = new ArrayList<>();
    }
    
    public String getBoardId() {
        return boardId;
    }
    
    public String getName() {
        return name;
    }
    
    public void setName(String name) {
        this.name = name;
    }
    
    public String getDescription() {
        return description;
    }
    
    public void setDescription(String description) {
        this.description = description;
    }
    
    public List<TaskList> getLists() {
        return new ArrayList<>(lists);
    }
    
    public void addList(TaskList list) {
        if (list != null && !lists.contains(list)) {
            list.setPosition(lists.size());
            lists.add(list);
        }
    }
    
    public void removeList(TaskList list) {
        if (lists.remove(list)) {
            // Remove all tasks from this list from allTasks map
            for (Task task : list.getTasks()) {
                allTasks.remove(task.getTaskId());
            }
        }
    }
    
    public TaskList getListById(String listId) {
        return lists.stream()
                   .filter(l -> l.getListId().equals(listId))
                   .findFirst()
                   .orElse(null);
    }
    
    public void addTask(Task task, TaskList list) {
        if (task != null && list != null && lists.contains(list)) {
            list.addTask(task);
            allTasks.put(task.getTaskId(), task);
        }
    }
    
    public void moveTask(Task task, TaskList fromList, TaskList toList) {
        if (task != null && fromList != null && toList != null && 
            lists.contains(fromList) && lists.contains(toList)) {
            fromList.removeTask(task);
            toList.addTask(task);
        }
    }
    
    public Task getTaskById(String taskId) {
        return allTasks.get(taskId);
    }
    
    public List<Task> getAllTasks() {
        return new ArrayList<>(allTasks.values());
    }
    
    public List<User> getMembers() {
        return new ArrayList<>(members);
    }
    
    public void addMember(User user) {
        if (user != null && !members.contains(user)) {
            members.add(user);
        }
    }
    
    public void removeMember(User user) {
        members.remove(user);
    }
    
    @Override
    public String toString() {
        return "Board{id='" + boardId + "', name='" + name + "', lists=" + lists.size() + 
               ", tasks=" + allTasks.size() + ", members=" + members.size() + "}";
    }
}

