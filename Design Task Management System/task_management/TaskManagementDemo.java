package task_management;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Demo class to demonstrate the Task Management System
 */
class TaskManagementDemo {
    public static void main(String[] args) {
        TaskManagementService service = new TaskManagementService();
        
        System.out.println("=== Task Management System Demo ===\n");
        
        // Create users
        System.out.println("1. Creating Users...");
        User alice = service.createUser("Alice", "alice@example.com");
        User bob = service.createUser("Bob", "bob@example.com");
        User charlie = service.createUser("Charlie", "charlie@example.com");
        System.out.println("   Created: " + alice.getName() + ", " + bob.getName() + ", " + charlie.getName());
        
        // Create project
        System.out.println("\n2. Creating Project...");
        Project project = service.createProject("Website Redesign");
        System.out.println("   " + project);
        
        // Create board
        System.out.println("\n3. Creating Board...");
        Board board = service.createBoard("Development Board", project.getProjectId());
        System.out.println("   " + board);
        
        // Add members to board
        board.addMember(alice);
        board.addMember(bob);
        board.addMember(charlie);
        
        // Create lists
        System.out.println("\n4. Creating Task Lists...");
        TaskList todoList = service.createList("To Do", board.getBoardId());
        TaskList inProgressList = service.createList("In Progress", board.getBoardId());
        TaskList doneList = service.createList("Done", board.getBoardId());
        System.out.println("   Created lists: " + todoList.getName() + ", " + 
                         inProgressList.getName() + ", " + doneList.getName());
        
        // Create tasks
        System.out.println("\n5. Creating Tasks...");
        Task task1 = service.createTask("Design Homepage", "Create new homepage design", 
                                       board.getBoardId(), todoList.getListId());
        Task task2 = service.createTask("Implement Login", "Add user authentication", 
                                       board.getBoardId(), todoList.getListId());
        Task task3 = service.createTask("Write API Documentation", "Document all endpoints", 
                                       board.getBoardId(), inProgressList.getListId());
        Task task4 = service.createTask("Fix Bug #123", "Resolve navigation issue", 
                                       board.getBoardId(), doneList.getListId());
        
        System.out.println("   Created tasks:");
        System.out.println("   - " + task1);
        System.out.println("   - " + task2);
        System.out.println("   - " + task3);
        System.out.println("   - " + task4);
        
        // Assign tasks
        System.out.println("\n6. Assigning Tasks...");
        service.assignTask(task1.getTaskId(), alice.getUserId());
        service.assignTask(task2.getTaskId(), bob.getUserId());
        service.assignTask(task3.getTaskId(), charlie.getUserId());
        System.out.println("   Tasks assigned to team members");
        
        // Set priorities and due dates
        System.out.println("\n7. Setting Priorities and Due Dates...");
        service.setTaskPriority(task1.getTaskId(), Task.Priority.HIGH);
        service.setTaskPriority(task2.getTaskId(), Task.Priority.URGENT);
        service.setTaskDueDate(task2.getTaskId(), LocalDateTime.now().plusDays(2));
        System.out.println("   Priorities and due dates set");
        
        // Add comments
        System.out.println("\n8. Adding Comments...");
        service.addCommentToTask(task1.getTaskId(), "Need to review color scheme");
        service.addCommentToTask(task1.getTaskId(), "Client approved the design");
        System.out.println("   Comments added to tasks");
        
        // Add labels
        task1.addLabel("frontend");
        task1.addLabel("design");
        task2.addLabel("backend");
        task2.addLabel("security");
        System.out.println("   Labels added to tasks");
        
        // Move task
        System.out.println("\n9. Moving Task...");
        System.out.println("   Moving task from 'To Do' to 'In Progress'");
        service.moveTask(task1.getTaskId(), todoList.getListId(), inProgressList.getListId(), 
                        board.getBoardId());
        service.updateTaskStatus(task1.getTaskId(), Task.Status.IN_PROGRESS);
        System.out.println("   Task moved successfully");
        
        // Search and filter
        System.out.println("\n10. Search and Filter Operations...");
        
        List<Task> aliceTasks = service.getTasksByAssignee(alice.getUserId());
        System.out.println("   Tasks assigned to Alice: " + aliceTasks.size());
        
        List<Task> highPriorityTasks = service.getTasksByPriority(Task.Priority.HIGH);
        System.out.println("   High priority tasks: " + highPriorityTasks.size());
        
        List<Task> inProgressTasks = service.getTasksByStatus(Task.Status.IN_PROGRESS);
        System.out.println("   In Progress tasks: " + inProgressTasks.size());
        
        List<Task> frontendTasks = service.getTasksByLabel("frontend");
        System.out.println("   Frontend tasks: " + frontendTasks.size());
        
        List<Task> searchResults = service.searchTasksByTitle("Login");
        System.out.println("   Tasks with 'Login' in title: " + searchResults.size());
        
        // Display board summary
        System.out.println("\n11. Board Summary...");
        System.out.println("   " + board);
        System.out.println("   Lists:");
        for (TaskList list : board.getLists()) {
            System.out.println("     - " + list.getName() + ": " + list.getTaskCount() + " tasks");
        }
        
        System.out.println("\n=== Demo Complete ===");
    }
}

