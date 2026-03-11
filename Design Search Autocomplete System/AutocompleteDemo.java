import java.util.Arrays;
import java.util.List;

/**
 * Demo class to demonstrate the Search Autocomplete System
 */
class AutocompleteDemo {
    public static void main(String[] args) {
        // Initialize the autocomplete service
        AutocompleteService service = new AutocompleteService();
        
        // Pre-populate with some words
        List<String> dictionary = Arrays.asList(
            "apple", "application", "apply", "app",
            "banana", "band", "bandana",
            "cat", "car", "card", "care", "careful",
            "dog", "door", "dolphin",
            "elephant", "eleven", "elevator"
        );
        service.initializeDictionary(dictionary);
        
        // Simulate user searches to build frequency
        service.recordSelection("apple");
        service.recordSelection("apple");
        service.recordSelection("application");
        service.recordSelection("app");
        
        // Test autocomplete suggestions
        System.out.println("=== Autocomplete Suggestions ===");
        
        System.out.println("\nSearch for 'app':");
        List<String> suggestions = service.getSuggestions("app", 5);
        suggestions.forEach(s -> System.out.println("  - " + s));
        
        System.out.println("\nSearch for 'ca':");
        suggestions = service.getSuggestions("ca", 5);
        suggestions.forEach(s -> System.out.println("  - " + s));
        
        System.out.println("\nSearch for 'ele':");
        suggestions = service.getSuggestions("ele", 5);
        suggestions.forEach(s -> System.out.println("  - " + s));
        
        System.out.println("\nSearch for 'xyz':");
        suggestions = service.getSuggestions("xyz", 5);
        if (suggestions.isEmpty()) {
            System.out.println("  No suggestions found");
        } else {
            suggestions.forEach(s -> System.out.println("  - " + s));
        }
    }
}

