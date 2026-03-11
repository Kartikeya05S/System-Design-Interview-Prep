/**
 * Demo/Driver class showing the URL Shortener system in action
 */
public class URLShorteningDemo {
    public static void main(String[] args) {
        System.out.println("=== URL Shortening System Demo ===\n");

        // Initialize the service
        URLShorteningService service = new URLShorteningService("https://short.url/");

        // Test 1: Simple URL shortening
        System.out.println("Test 1: Simple URL Shortening");
        System.out.println("------------------------------");
        try {
            ShortenURLRequest request1 = new ShortenURLRequest("www.google.com");
            ShortenURLResponse response1 = service.shortenURL(request1);
            printResponse(response1);
        } catch (Exception e) {
            System.out.println("Error: " + e.getMessage());
        }

        // Test 2: URL shortening with custom alias
        System.out.println("\nTest 2: URL Shortening with Custom Alias");
        System.out.println("----------------------------------------");
        try {
            ShortenURLRequest request2 = new ShortenURLRequest("www.github.com/design-patterns");
            request2.setCustomAlias("github-design");
            ShortenURLResponse response2 = service.shortenURL(request2);
            printResponse(response2);
        } catch (Exception e) {
            System.out.println("Error: " + e.getMessage());
        }

        // Test 3: URL shortening with expiration
        System.out.println("\nTest 3: URL Shortening with Expiration (30 minutes)");
        System.out.println("---------------------------------------------------");
        try {
            ShortenURLRequest request3 = new ShortenURLRequest("www.example.com/temp-offer");
            request3.setExpirationTimeInMinutes(30L);
            ShortenURLResponse response3 = service.shortenURL(request3);
            printResponse(response3);
        } catch (Exception e) {
            System.out.println("Error: " + e.getMessage());
        }

        // Test 4: URL with both custom alias and expiration
        System.out.println("\nTest 4: URL with Custom Alias and Expiration");
        System.out.println("-------------------------------------------");
        try {
            ShortenURLRequest request4 = new ShortenURLRequest("www.youtube.com/watch?v=dQw4w9WgXcQ");
            request4.setCustomAlias("rickroll");
            request4.setExpirationTimeInMinutes(60L);
            ShortenURLResponse response4 = service.shortenURL(request4);
            printResponse(response4);
        } catch (Exception e) {
            System.out.println("Error: " + e.getMessage());
        }

        // Test 5: Redirect using short code
        System.out.println("\nTest 5: Redirect Using Short Code");
        System.out.println("--------------------------------");
        try {
            // First, get the short code from Test 1
            ShortenURLRequest req = new ShortenURLRequest("www.google.com");
            ShortenURLResponse resp = service.shortenURL(req);
            String shortCode = resp.getShortCode();

            // Now redirect
            RedirectResponse redirectResp = service.redirect(shortCode);
            printRedirectResponse(redirectResp);
        } catch (Exception e) {
            System.out.println("Error: " + e.getMessage());
        }

        // Test 6: Redirect using custom alias
        System.out.println("\nTest 6: Redirect Using Custom Alias");
        System.out.println("-----------------------------------");
        try {
            RedirectResponse redirectResp = service.redirectByAlias("github-design");
            printRedirectResponse(redirectResp);
        } catch (Exception e) {
            System.out.println("Error: " + e.getMessage());
        }

        // Test 7: Duplicate alias handling
        System.out.println("\nTest 7: Duplicate Alias Handling (should fail)");
        System.out.println("--------------------------------------------");
        try {
            ShortenURLRequest request7 = new ShortenURLRequest("www.linkedin.com");
            request7.setCustomAlias("github-design"); // Same alias as Test 2
            ShortenURLResponse response7 = service.shortenURL(request7);
            printResponse(response7);
        } catch (AliasAlreadyTakenException e) {
            System.out.println("✓ Caught expected exception: " + e.getMessage());
        } catch (Exception e) {
            System.out.println("Error: " + e.getMessage());
        }

        // Test 8: Invalid alias format
        System.out.println("\nTest 8: Invalid Alias Format (should fail)");
        System.out.println("----------------------------------------");
        try {
            ShortenURLRequest request8 = new ShortenURLRequest("www.twitter.com");
            request8.setCustomAlias("invalid alias!@#"); // Invalid characters
            ShortenURLResponse response8 = service.shortenURL(request8);
            printResponse(response8);
        } catch (Exception e) {
            System.out.println("Error: " + e.getMessage());
        }

        // Test 9: Invalid URL format
        System.out.println("\nTest 9: Invalid URL Format (should fail)");
        System.out.println("--------------------------------------");
        try {
            ShortenURLRequest request9 = new ShortenURLRequest("not a valid url");
            ShortenURLResponse response9 = service.shortenURL(request9);
            printResponse(response9);
        } catch (Exception e) {
            System.out.println("Error: " + e.getMessage());
        }

        // Test 10: Statistics
        System.out.println("\nTest 10: URL Statistics");
        System.out.println("---------------------");
        try {
            // Create a URL and access it multiple times
            ShortenURLRequest req = new ShortenURLRequest("www.stackoverflow.com");
            ShortenURLResponse resp = service.shortenURL(req);
            String shortCode = resp.getShortCode();

            // Simulate multiple accesses
            for (int i = 0; i < 5; i++) {
                service.redirect(shortCode);
            }

            // Get statistics
            ShortenedURL stats = service.getURLStats(shortCode);
            System.out.println("Short Code: " + stats.getShortCode());
            System.out.println("Original URL: " + stats.getOriginalURL());
            System.out.println("Visit Count: " + stats.getVisitCount());
            System.out.println("Created At: " + new java.util.Date(stats.getCreatedAt()));
        } catch (Exception e) {
            System.out.println("Error: " + e.getMessage());
        }

        // Test 11: URL Not Found
        System.out.println("\nTest 11: URL Not Found Handling");
        System.out.println("------------------------------");
        try {
            service.redirect("nonexistent");
        } catch (URLNotFoundException e) {
            System.out.println("✓ Caught expected exception: " + e.getMessage());
        }

        // Test 12: System Statistics
        System.out.println("\nTest 12: System Statistics");
        System.out.println("-----------------------");
        System.out.println("Total Shortened URLs: " + service.getTotalShortenedURLCount());

        // Test 13: URL Deactivation
        System.out.println("\nTest 13: URL Deactivation");
        System.out.println("-------------------------");
        try {
            ShortenURLRequest req = new ShortenURLRequest("www.netflix.com");
            ShortenURLResponse resp = service.shortenURL(req);
            String shortCode = resp.getShortCode();

            System.out.println("Created: " + resp.getShortURL());

            // Try to access before deactivation
            RedirectResponse redirect1 = service.redirect(shortCode);
            System.out.println("Before deactivation - Visits: " + redirect1.getVisitCount());

            // Deactivate
            service.deactivateURL(shortCode);
            System.out.println("URL deactivated");

            // Try to access after deactivation
            RedirectResponse redirect2 = service.redirect(shortCode);
        } catch (URLNotFoundException e) {
            System.out.println("✓ Caught expected exception after deactivation: " + e.getMessage());
        } catch (Exception e) {
            System.out.println("Error: " + e.getMessage());
        }

        // Test 14: Cleanup expired URLs
        System.out.println("\nTest 14: Cleanup Expired URLs");
        System.out.println("----------------------------");
        int cleaned = service.cleanupExpiredURLs();
        System.out.println("Cleaned up " + cleaned + " expired URLs");

        System.out.println("\n=== Demo Complete ===");
    }

    private static void printResponse(ShortenURLResponse response) {
        System.out.println("Success: " + response.isSuccess());
        System.out.println("Message: " + response.getMessage());
        if (response.isSuccess()) {
            System.out.println("Short Code: " + response.getShortCode());
            System.out.println("Short URL: " + response.getShortURL());
            System.out.println("Original URL: " + response.getOriginalURL());
            if (response.getCustomAlias() != null) {
                System.out.println("Custom Alias: " + response.getCustomAlias());
            }
            if (response.getExpirationTime() != null) {
                System.out.println("Expires At: " + new java.util.Date(response.getExpirationTime()));
            }
        }
    }

    private static void printRedirectResponse(RedirectResponse response) {
        System.out.println("Found: " + response.isFound());
        if (response.isFound()) {
            System.out.println("Original URL: " + response.getOriginalURL());
            System.out.println("Visit Count: " + response.getVisitCount());
        }
        System.out.println("Message: " + response.getMessage());
    }
}
