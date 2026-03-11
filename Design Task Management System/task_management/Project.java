package task_management;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Project represents a project that can contain multiple boards.
 * Similar to workspaces in Asana or teams in ClickUp.
 */
class Project {
    private String projectId;
    private String name;
    private String description;
    private List<Board> boards;
    private List<User> members;
    
    public Project(String name) {
        this.projectId = UUID.randomUUID().toString();
        this.name = name;
        this.description = "";
        this.boards = new ArrayList<>();
        this.members = new ArrayList<>();
    }
    
    public String getProjectId() {
        return projectId;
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
    
    public List<Board> getBoards() {
        return new ArrayList<>(boards);
    }
    
    public void addBoard(Board board) {
        if (board != null && !boards.contains(board)) {
            boards.add(board);
        }
    }
    
    public void removeBoard(Board board) {
        boards.remove(board);
    }
    
    public Board getBoardById(String boardId) {
        return boards.stream()
                    .filter(b -> b.getBoardId().equals(boardId))
                    .findFirst()
                    .orElse(null);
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
    
    public int getTotalTasks() {
        return boards.stream()
                    .mapToInt(b -> b.getAllTasks().size())
                    .sum();
    }
    
    @Override
    public String toString() {
        return "Project{id='" + projectId + "', name='" + name + "', boards=" + boards.size() + 
               ", members=" + members.size() + ", totalTasks=" + getTotalTasks() + "}";
    }
}

