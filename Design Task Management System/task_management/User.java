package task_management;

import java.util.UUID;

/**
 * User class represents a user in the task management system.
 * Similar to users in Trello, Asana, and ClickUp.
 */
class User {
    private String userId;
    private String name;
    private String email;
    
    public User(String name, String email) {
        this.userId = UUID.randomUUID().toString();
        this.name = name;
        this.email = email;
    }
    
    public String getUserId() {
        return userId;
    }
    
    public String getName() {
        return name;
    }
    
    public void setName(String name) {
        this.name = name;
    }
    
    public String getEmail() {
        return email;
    }
    
    public void setEmail(String email) {
        this.email = email;
    }
    
    @Override
    public String toString() {
        return "User{id='" + userId + "', name='" + name + "', email='" + email + "'}";
    }
}

