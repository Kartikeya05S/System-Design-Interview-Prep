import java.util.List;

class SearchEngineDemo {

    public static void main(String[] args) {

        // ── Index documents ─────────────────────────────────────────────────
        SearchEngine engine = new SearchEngine(new TFRankingStrategy());

        engine.addDocument(new Document("d1", "Introduction to Java",
                "Java is a popular programming language. Java is used in web development, "
                + "mobile apps, and enterprise software. Java is versatile and powerful."));

        engine.addDocument(new Document("d2", "Python for Data Science",
                "Python is widely used in data science and machine learning. "
                + "Python has many libraries for data analysis and visualization."));

        engine.addDocument(new Document("d3", "Web Development with JavaScript",
                "JavaScript is essential for web development. Modern web apps use "
                + "JavaScript frameworks like React and Angular."));

        engine.addDocument(new Document("d4", "Java vs Python",
                "Java and Python are both popular languages. Java is preferred for "
                + "enterprise apps while Python excels in data science and scripting."));

        engine.addDocument(new Document("d5", "Machine Learning Basics",
                "Machine learning is a subset of artificial intelligence. "
                + "Python is the most popular language for machine learning."));

        System.out.println("=".repeat(55));
        System.out.println("  SEARCH ENGINE  —  DEMO");
        System.out.println("=".repeat(55));
        System.out.println("Indexed " + engine.getDocumentCount() + " documents.\n");

        // ─────────────────────────────────────────────────────────────────────
        header("1. Single keyword search — TF Ranking");
        // ─────────────────────────────────────────────────────────────────────
        printResults(engine.search("java"));
        // d1 mentions "java" 3 times, d4 mentions it 2 times

        // ─────────────────────────────────────────────────────────────────────
        header("2. Multi-keyword search");
        // ─────────────────────────────────────────────────────────────────────
        printResults(engine.search("python data science"));

        // ─────────────────────────────────────────────────────────────────────
        header("3. Case-insensitive search");
        // ─────────────────────────────────────────────────────────────────────
        printResults(engine.search("JAVASCRIPT Web"));

        // ─────────────────────────────────────────────────────────────────────
        header("4. Search with no results");
        // ─────────────────────────────────────────────────────────────────────
        List<SearchResult> results = engine.search("rust");
        if (results.isEmpty()) {
            System.out.println("  No results found.");
        }

        // ─────────────────────────────────────────────────────────────────────
        header("5. Switch to TF-IDF Ranking");
        // ─────────────────────────────────────────────────────────────────────
        engine.setRankingStrategy(new TFIDFRankingStrategy());
        System.out.println("  Searching 'python' with TF-IDF:");
        printResults(engine.search("python"));
        // TF-IDF penalizes common words, rewards rare ones

        // ─────────────────────────────────────────────────────────────────────
        header("6. TF-IDF: 'machine learning'");
        // ─────────────────────────────────────────────────────────────────────
        printResults(engine.search("machine learning"));

        System.out.println("\n" + "=".repeat(55));
    }

    private static void header(String title) {
        System.out.println("\n--- " + title + " ---");
    }

    private static void printResults(List<SearchResult> results) {
        System.out.println("  Score     Document");
        System.out.println("  -----     --------");
        for (SearchResult r : results) {
            System.out.println(r);
        }
    }
}
