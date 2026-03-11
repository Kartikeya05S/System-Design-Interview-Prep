/**
 * Demo/Driver class for Notification System
 * Shows all features in action
 */
public class NotificationSystemDemo {
    public static void main(String[] args) throws Exception {
        System.out.println("╔════════════════════════════════════════════════════════════════╗");
        System.out.println("║          NOTIFICATION SYSTEM - COMPREHENSIVE DEMO              ║");
        System.out.println("╚════════════════════════════════════════════════════════════════╝\n");

        // Initialize service with 3 threads, 3 retries, 500ms delay
        NotificationService service = new NotificationService(3, 3, 500);

        // Test 1: Send Email notification
        System.out.println("Test 1: Send Email Notification");
        System.out.println("────────────────────────────────");
        try {
            NotificationRequest emailRequest = new NotificationRequest(
                "user@example.com",
                NotificationChannel.EMAIL,
                "Welcome to our service!"
            );
            emailRequest.setSubject("Welcome Email");
            
            NotificationResponse response = service.sendAsync(emailRequest);
            System.out.println("Response: " + response);
            System.out.println();
        } catch (Exception e) {
            System.out.println("Error: " + e.getMessage() + "\n");
        }

        // Test 2: Send SMS notification
        System.out.println("Test 2: Send SMS Notification");
        System.out.println("─────────────────────────────");
        try {
            NotificationRequest smsRequest = new NotificationRequest(
                "9876543210",
                NotificationChannel.SMS,
                "Your OTP is 123456"
            );
            
            NotificationResponse response = service.sendAsync(smsRequest);
            System.out.println("Response: " + response);
            System.out.println();
        } catch (Exception e) {
            System.out.println("Error: " + e.getMessage() + "\n");
        }

        // Test 3: Send Push notification
        System.out.println("Test 3: Send Push Notification");
        System.out.println("──────────────────────────────");
        try {
            NotificationRequest pushRequest = new NotificationRequest(
                "550e8400-e29b-41d4-a716-446655440000",
                NotificationChannel.PUSH,
                "You have a new message!"
            );
            pushRequest.setSubject("New Message");
            
            NotificationResponse response = service.sendAsync(pushRequest);
            System.out.println("Response: " + response);
            System.out.println();
        } catch (Exception e) {
            System.out.println("Error: " + e.getMessage() + "\n");
        }

        // Test 4: Invalid email (should fail validation)
        System.out.println("Test 4: Invalid Email Address");
        System.out.println("───────────────────────────────");
        try {
            NotificationRequest invalidEmail = new NotificationRequest(
                "invalid-email",
                NotificationChannel.EMAIL,
                "Test message"
            );
            
            service.sendAsync(invalidEmail);
        } catch (InvalidNotificationException e) {
            System.out.println("✓ Caught expected exception: " + e.getMessage());
            System.out.println();
        }

        // Test 5: SMS with message too long (should fail validation)
        System.out.println("Test 5: SMS Message Too Long");
        System.out.println("──────────────────────────────");
        try {
            NotificationRequest longSMS = new NotificationRequest(
                "9876543210",
                NotificationChannel.SMS,
                "This is a very long SMS message that exceeds the 160 character limit " +
                "which is standard for SMS notifications and should be rejected by the system"
            );
            
            service.sendAsync(longSMS);
        } catch (InvalidNotificationException e) {
            System.out.println("✓ Caught expected exception: " + e.getMessage());
            System.out.println();
        }

        // Test 6: Invalid phone number
        System.out.println("Test 6: Invalid Phone Number");
        System.out.println("────────────────────────────────");
        try {
            NotificationRequest invalidPhone = new NotificationRequest(
                "123",
                NotificationChannel.SMS,
                "Test message"
            );
            
            service.sendAsync(invalidPhone);
        } catch (InvalidNotificationException e) {
            System.out.println("✓ Caught expected exception: " + e.getMessage());
            System.out.println();
        }

        // Test 7: Missing message body
        System.out.println("Test 7: Missing Message Body");
        System.out.println("──────────────────────────────");
        try {
            NotificationRequest noBody = new NotificationRequest(
                "user@example.com",
                NotificationChannel.EMAIL,
                ""
            );
            
            service.sendAsync(noBody);
        } catch (InvalidNotificationException e) {
            System.out.println("✓ Caught expected exception: " + e.getMessage());
            System.out.println();
        }

        // Test 8: Batch send multiple notifications
        System.out.println("Test 8: Batch Send Multiple Notifications");
        System.out.println("─────────────────────────────────────────");
        String[] emails = {"john@example.com", "jane@example.com", "bob@example.com"};
        String[] phones = {"9876543210", "9876543211", "9876543212"};
        
        for (int i = 0; i < 3; i++) {
            try {
                NotificationRequest req1 = new NotificationRequest(
                    emails[i],
                    NotificationChannel.EMAIL,
                    "Batch email notification " + (i + 1)
                );
                service.sendAsync(req1);
                
                NotificationRequest req2 = new NotificationRequest(
                    phones[i],
                    NotificationChannel.SMS,
                    "Batch SMS notification " + (i + 1)
                );
                service.sendAsync(req2);
            } catch (Exception e) {
                System.out.println("Error: " + e.getMessage());
            }
        }
        System.out.println("✓ Queued 6 notifications (3 emails + 3 SMS)");
        System.out.println();

        // Wait for notifications to be processed
        System.out.println("Waiting for notifications to be delivered...");
        System.out.println("(This may take a few seconds due to simulated delays and retries)");
        System.out.println();
        
        service.waitForCompletion(15000);  // Wait max 15 seconds

        // Test 9: Check statistics
        System.out.println("Test 9: Notification Statistics");
        System.out.println("────────────────────────────────");
        java.util.Map<String, Integer> stats = service.getNotificationStats();
        System.out.println("Statistics:");
        for (java.util.Map.Entry<String, Integer> entry : stats.entrySet()) {
            System.out.println("  " + entry.getKey() + ": " + entry.getValue());
        }
        System.out.println();

        // Test 10: Check notification status
        System.out.println("Test 10: Get Notification Status by ID");
        System.out.println("──────────────────────────────────────");
        java.util.List<Notification> allNotifications = service.getNotificationsByStatus(NotificationStatus.SENT);
        if (!allNotifications.isEmpty()) {
            Notification first = allNotifications.get(0);
            System.out.println("Notification ID: " + first.getNotificationId());
            System.out.println("Status: " + service.getStatus(first.getNotificationId()));
            System.out.println("Details: " + first);
        }
        System.out.println();

        // Test 11: Get failed notifications
        System.out.println("Test 11: Get Failed Notifications");
        System.out.println("─────────────────────────────────");
        java.util.List<Notification> failedNotifs = service.getNotificationsByStatus(NotificationStatus.FAILED);
        System.out.println("Number of failed notifications: " + failedNotifs.size());
        for (Notification notif : failedNotifs) {
            System.out.println("  - ID: " + notif.getNotificationId() + 
                             ", Recipient: " + notif.getRecipient() + 
                             ", Error: " + notif.getErrorMessage());
        }
        System.out.println();

        // Test 12: Get sent notifications
        System.out.println("Test 12: Get Successfully Sent Notifications");
        System.out.println("───────────────────────────────────────────");
        java.util.List<Notification> sentNotifs = service.getNotificationsByStatus(NotificationStatus.SENT);
        System.out.println("Number of successfully sent notifications: " + sentNotifs.size());
        System.out.println();

        // Shutdown
        System.out.println("Shutting down notification service...");
        service.shutdown();

        System.out.println("\n╔════════════════════════════════════════════════════════════════╗");
        System.out.println("║                      DEMO COMPLETE                               ║");
        System.out.println("╚════════════════════════════════════════════════════════════════╝");
    }
}
