# In-Memory File System — LLD Walkthrough

---

## Step 1: Start with what we're building

Before jumping into classes, look at a real terminal session:

```
$ mkdir home
$ mkdir home/alice
$ cd home/alice
$ touch notes.txt
$ echo "Hello" > notes.txt
$ cat notes.txt
Hello
$ ls
notes.txt
$ ls -l
-rwxr-xr-x    5  Mar 03 22:36  notes.txt
```

Ask yourself — **what entities do you see?**

Two things exist in a file system: **Files** and **Directories**.
A directory can contain files and other directories. This is a **tree**.

```
        /  (root)
        |
      home/
        |
      alice/
      /    \
 notes.txt  projects/
               |
            app.java
```

This gives us our first design clue.

---

## Step 2: Model the Tree — Composite Pattern

**Problem:** Files and Directories are different (files store content, directories store children), but the rest of the system wants to treat them uniformly — `resolve("/home/alice/notes.txt")` walks through directories AND lands on a file using the same logic.

**This is the textbook Composite Pattern:**

```
         FileSystemNode  (abstract)
          /          \
       File         Directory
      (leaf)       (composite — holds children)
```

The abstract base — `FileSystemNode.java`:

```java
abstract class FileSystemNode {
    protected String name;
    protected Directory parent;      // ← pointer back to parent (for .. and pwd)
    protected LocalDateTime createdAt;
    protected LocalDateTime modifiedAt;

    abstract boolean isDirectory();
    abstract long getSize();
}
```

**Why `parent` pointer?** Two reasons:
1. `cd ..` — needs to go up
2. `pwd` — needs to walk up to root to build the full path

The leaf — `File.java`:

```java
class File extends FileSystemNode {
    private String content;        // simple string storage

    void write(String text)  { this.content = text; }
    void append(String text) { this.content = content + "\n" + text; }
    String read()            { return content; }

    boolean isDirectory() { return false; }
    long getSize()        { return content.length(); }
}
```

The composite — `Directory.java`:

```java
class Directory extends FileSystemNode {
    private final Map<String, FileSystemNode> children;  // ← holds both files AND dirs

    void add(FileSystemNode node)          { children.put(node.getName(), node); }
    FileSystemNode get(String name)        { return children.get(name); }
    List<FileSystemNode> listChildren()    { return new ArrayList<>(children.values()); }

    boolean isDirectory() { return true; }
    long getSize()        { return sum of children sizes; }  // recursive!
}
```

**Why `LinkedHashMap` for children?** Preserves insertion order — so `ls` shows files in the order they were created, like a real terminal.

**Key insight:** `Directory.getSize()` calls `getSize()` on each child. If a child is a directory, it recurses. This is the power of Composite — the tree calculates its own size without any external logic.

---

## Step 3: The Engine — FileSystem class

We have nodes. Now we need something to **manage the tree** — track root, track current directory, and most importantly: **resolve paths**.

This is the hardest part. Think about what paths look like:

```
/home/alice          ← absolute (starts from root)
documents            ← relative (starts from current dir)
../bob               ← relative with parent traversal
./notes.txt          ← relative with explicit current
/                    ← root itself
```

`FileSystem.java` handles all of this with one method:

```java
class FileSystem {
    private final Directory root;
    private Directory current;       // ← tracks where "cd" has put us
```

### `resolve(path)` — the core algorithm:

```java
FileSystemNode resolve(String path) {
    // Step 1: pick starting point
    FileSystemNode node = path.startsWith("/") ? root : current;

    // Step 2: walk each segment
    for (String part : path.split("/")) {
        if (part.isEmpty() || part.equals("."))  continue;       // skip "." and empty
        if (part.equals("..")) {
            node = node.getParent() != null ? node.getParent() : node;  // go up
        } else if (node instanceof Directory) {
            FileSystemNode child = ((Directory) node).get(part);
            if (child == null) return null;   // path doesn't exist
            node = child;
        } else {
            return null;  // tried to descend into a file
        }
    }
    return node;
}
```

Walk through an example: resolve `"../bob"` when current = `/home/alice`

```
Start at: /home/alice
  ".." → go to parent → /home
  "bob" → lookup child "bob" → found → /home/bob
```

### `resolveParent(path)` — needed for creation commands (mkdir, touch):

When you say `mkdir home/alice`, you need to:
1. Find the parent directory (`home`)
2. Get the leaf name (`alice`)
3. Create it inside the parent

```java
Object[] resolveParent(String path) {
    int lastSlash = path.lastIndexOf('/');
    // split into parentPath + leafName
    // resolve parentPath
    // return {parentDir, leafName}
}
```

### `pwd()` — walk UP from current to root, collect names:

```
current = /home/alice
  alice → parent → home → parent → / (root, stop)
  result = "/" + "home" + "/" + "alice" = "/home/alice"
```

---

## Step 4: Now think about the Shell

We have a working tree with path resolution. Now we need a **shell** that:
1. Takes a string like `mkdir home/alice`
2. Parses it into command name + arguments
3. Executes the right logic

**Naive approach:** A giant `if-else` chain:

```java
// DON'T do this
if (name.equals("mkdir")) { ... }
else if (name.equals("cd")) { ... }
else if (name.equals("ls")) { ... }
// adding a new command = modifying this method = violates Open/Closed
```

**Better approach — Command Pattern:**

```
   Command (interface)
   │  execute(args, fs) → String
   │
   ├── MkdirCommand
   ├── CdCommand
   ├── TouchCommand
   ├── LsCommand
   ├── PwdCommand
   ├── CatCommand
   └── EchoCommand
```

`Shell.java` stores them in a map:

```java
class Shell {
    private final Map<String, Command> commands;

    Shell() {
        commands.put("mkdir", new MkdirCommand());
        commands.put("cd",    new CdCommand());
        commands.put("ls",    new LsCommand());
        // ...
    }

    String execute(String line) {
        String[] tokens = tokenize(line);         // handles "quoted strings"
        String name = tokens[0];                  // "mkdir"
        String[] args = rest of tokens;           // ["home/alice"]
        Command cmd = commands.get(name);         // lookup
        if (cmd == null) return "command not found";
        return cmd.execute(args, fs);             // dispatch
    }
}
```

**Why is this better?** Adding a new command = write one new class + one `registerCommand()` call. Zero changes to Shell, zero changes to other commands. **Open/Closed Principle.**

```java
// Anyone can extend the shell:
shell.registerCommand("rm", new RmCommand());
```

---

## Step 5: The Commands — each one is simple

Each command is a small, focused class. Let's walk through the interesting ones.

### MkdirCommand

```
Input:  "mkdir home/alice"
Steps:  resolveParent("home/alice") → {homeDir, "alice"}
        homeDir already has "alice"?  → error
        else → homeDir.add(new Directory("alice"))
```

### EchoCommand — the trickiest one

```
"echo Hello World"            → just print "Hello World"
"echo Hello > file.txt"       → write "Hello" into file.txt
"echo More >> file.txt"       → append "More" to file.txt
```

It scans args for `>` or `>>`, splits into text + filepath, then writes/appends. If the file doesn't exist, it auto-creates it (like a real shell).

### CdCommand

```
resolve(path) → node
node is null?       → "No such file or directory"
node is a File?     → "Not a directory"
node is Directory?  → set as current
```

---

## Step 6: The `ls` Problem — Strategy Pattern

`ls` has two output formats:

```
$ ls
notes.txt  projects/

$ ls -l
-rwxr-xr-x        25  Mar 03 22:36  notes.txt
drwxr-xr-x         0  Mar 03 22:36  projects/
```

**Naive approach:** An `if-else` inside LsCommand:

```java
// DON'T do this
if (detailed) { format each node with type/size/date... }
else { just join names... }
// adding a new format (ls -R, ls -a) = modifying LsCommand
```

**Better approach — Strategy Pattern:**

```
   LsFormatter (interface)
       │  format(List<FileSystemNode>) → String
       │
       ├── SimpleLsFormatter      →  "notes.txt  projects/"
       └── DetailedLsFormatter    →  "-rwxr-xr-x  25  Mar 03..."
```

`LsCommand.java` just picks the strategy:

```java
LsFormatter formatter = detailed ? new DetailedLsFormatter()
                                 : new SimpleLsFormatter();
return formatter.format(children);
```

Want to add `ls -R` (recursive)? Write `RecursiveLsFormatter`. Zero changes to `LsCommand`.

---

## Step 7: How it all connects

```
User types: echo "Hello" > notes.txt
                │
                ▼
┌─────────────────────────────┐
│  Shell                      │
│  1. tokenize()              │──→  ["echo", "Hello", ">", "notes.txt"]
│  2. lookup commands map     │──→  EchoCommand
│  3. cmd.execute(args, fs)   │
└─────────────┬───────────────┘
              │
              ▼
┌─────────────────────────────┐
│  EchoCommand                │
│  1. find ">" in args        │
│  2. text = "Hello"          │
│  3. fs.resolve("notes.txt") │──→  null (doesn't exist yet)
│  4. fs.resolveParent(...)   │──→  {currentDir, "notes.txt"}
│  5. create File, add to dir │
│  6. file.write("Hello")     │
└─────────────┬───────────────┘
              │
              ▼
┌─────────────────────────────┐
│  Directory (current)        │
│  children: {                │
│    "notes.txt" → File ──────┼──→  content: "Hello"
│  }                          │
└─────────────────────────────┘
```

---

## Summary: The 3 patterns and WHY

| Pattern | Problem it solves | Where |
|---|---|---|
| **Composite** | Files and directories form a tree; treat them uniformly for path traversal | `FileSystemNode` / `File` / `Directory` |
| **Command** | Shell needs to dispatch many commands; must be extensible without modifying dispatcher | `Command` interface + 7 implementations + `Shell` map |
| **Strategy** | `ls` has multiple output formats; must be swappable without modifying `LsCommand` | `LsFormatter` + `Simple` / `Detailed` |

## The mental model to reach this design

1. **What are the nouns?** → File, Directory → Composite
2. **What are the verbs?** → mkdir, cd, ls, ... → Command Pattern
3. **What varies independently?** → ls formatting → Strategy Pattern

---

## File Structure

```
In-Memory File System/
├── FileSystemNode.java       ← abstract composite base
├── File.java                 ← leaf (stores string content)
├── Directory.java            ← composite (LinkedHashMap children)
├── FileSystem.java           ← resolve(), resolveParent(), changeDirectory(), pwd()
├── LsFormatter.java          ← strategy interface
├── SimpleLsFormatter.java    ← "notes.txt  projects/"
├── DetailedLsFormatter.java  ← "-rwxr-xr-x  25  Mar 03  notes.txt"
├── Command.java              ← interface: execute(args, fs)
├── MkdirCommand.java
├── TouchCommand.java
├── CdCommand.java
├── PwdCommand.java
├── LsCommand.java
├── CatCommand.java
├── EchoCommand.java          ← supports > and >> redirection
├── Shell.java                ← tokenizer + dispatcher + registerCommand()
└── InMemoryFileSystemDemo.java
```
