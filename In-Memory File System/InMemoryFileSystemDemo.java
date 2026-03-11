class InMemoryFileSystemDemo {

    public static void main(String[] args) {
        Shell shell = new Shell();

        String[] commands = {
            // Basic navigation
            "pwd",
            "mkdir home",
            "mkdir home/alice",
            "cd home/alice",
            "pwd",

            // File creation and content
            "touch notes.txt",
            "echo \"Hello, Alice!\" > notes.txt",
            "echo \"Second line\" >> notes.txt",
            "cat notes.txt",

            // Nested structure
            "mkdir projects",
            "touch projects/app.java",

            // ls simple
            "ls",

            // ls detailed
            "ls -l",

            // Navigate up and back to root
            "cd ..",
            "pwd",
            "ls",
            "cd /",
            "ls -l",

            // ── Error cases ───────────────────────────────────────────
            "cd ghost",                      // no such directory
            "cat notes.txt",                 // wrong directory
            "cat /home/alice/notes.txt",     // absolute path works
            "mkdir home",                    // already exists
            "cd /home/alice/notes.txt",      // cd into a file
        };

        System.out.println("=".repeat(55));
        System.out.println("  IN-MEMORY FILE SYSTEM  —  DEMO");
        System.out.println("=".repeat(55));

        for (String cmd : commands) {
            System.out.println("\n" + shell.prompt() + cmd);
            String result = shell.execute(cmd);
            if (!result.isEmpty()) System.out.println(result);
        }

        System.out.println("\n" + "=".repeat(55));

        // Uncomment to run interactively:
        // shell.runInteractive();
    }
}
