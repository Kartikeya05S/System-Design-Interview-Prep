import java.util.*;

/**
 * Parses string-based commands and dispatches to registered Command objects.
 * Open/Closed: extend by calling registerCommand() — no existing code changes needed.
 */
class Shell {

    private final FileSystem fs;
    private final Map<String, Command> commands;

    Shell() {
        this.fs = new FileSystem();
        this.commands = new LinkedHashMap<>();
        registerDefaults();
    }

    private void registerDefaults() {
        commands.put("mkdir", new MkdirCommand());
        commands.put("cd",    new CdCommand());
        commands.put("touch", new TouchCommand());
        commands.put("ls",    new LsCommand());
        commands.put("pwd",   new PwdCommand());
        commands.put("cat",   new CatCommand());
        commands.put("echo",  new EchoCommand());
    }

    /** Register a custom command without modifying Shell internals. */
    void registerCommand(String name, Command command) {
        commands.put(name, command);
    }

    /** Execute one command line; returns output or error message. */
    String execute(String line) {
        line = line.trim();
        if (line.isEmpty() || line.startsWith("#")) return "";
        String[] tokens = tokenize(line);
        String name = tokens[0];
        String[] args = Arrays.copyOfRange(tokens, 1, tokens.length);
        Command cmd = commands.get(name);
        if (cmd == null) return name + ": command not found";
        return cmd.execute(args, fs);
    }

    /**
     * Tokenises a command line respecting double-quoted strings.
     * e.g.  echo "hello world" > file.txt  →  [echo, hello world, >, file.txt]
     */
    private String[] tokenize(String line) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (char c : line.toCharArray()) {
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (c == ' ' && !inQuotes) {
                if (current.length() > 0) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
            } else {
                current.append(c);
            }
        }
        if (current.length() > 0) tokens.add(current.toString());
        return tokens.toArray(new String[0]);
    }

    String prompt() { return fs.pwd() + " $ "; }

    void runInteractive() {
        Scanner scanner = new Scanner(System.in);
        System.out.println("In-Memory File System  |  type 'exit' to quit\n");
        while (scanner.hasNextLine()) {
            System.out.print(prompt());
            String line = scanner.nextLine();
            if (line.trim().equals("exit") || line.trim().equals("quit")) {
                System.out.println("Bye!");
                break;
            }
            String result = execute(line);
            if (!result.isEmpty()) System.out.println(result);
        }
    }
}
