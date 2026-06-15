<div class="title-page">
<div class="title">In-Memory File System</div>
<div class="subtitle">A Complete System Design — LLD + Scaling to Distributed Storage</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

A Unix-style file system, in memory, driven by a tiny shell:
`mkdir`, `touch`, `cd`, `ls`, `pwd`, `cat`, `echo` with redirects.
Two patterns earn their keep: **Composite** for the file/directory
tree, and **Command** for the shell verbs.

# Part I — The Problem

## Chapter 1 — What an in-memory FS does

```text
/ $ mkdir home
/ $ cd home
/home $ mkdir alice
/home $ cd alice
/home/alice $ touch notes.txt
/home/alice $ echo "hello" > notes.txt
/home/alice $ cat notes.txt
hello
/home/alice $ pwd
/home/alice
/home/alice $ cd ..
/home $
```

A POSIX-like shell over an in-memory tree.

## Chapter 2 — Requirements

### Functional
- Tree of nodes — **files (leaves)** and **directories (composites)**.
- Standard commands: `pwd`, `cd`, `ls`, `mkdir`, `touch`, `cat`,
  `echo` (with `>` write and `>>` append).
- Absolute and relative paths: `/home/alice`, `../docs`, `.`.
- Simple shell REPL.

### Non-functional
- **Open-Closed**: adding `rm` doesn't touch the shell.
- **Type-safe path resolution** (no Object[] returns).
- Testable: commands return strings, don't print.

### Out of scope
- Persistence to disk.
- Permissions / users / groups.
- Hard / symbolic links.

## Chapter 3 — One sentence

> *"An in-memory POSIX-like file system using the Composite
> pattern for the file/directory tree and the Command pattern
> for shell verbs."*

# Part II — Low-Level Design

## Chapter 4 — The class diagram

```text
                ┌──────────────────┐
                │ FileSystemNode   │ ← abstract base
                │  name             │
                │  parent           │
                │  isDirectory()    │
                │  touch()          │
                └────┬─────┬────────┘
                     │     │
              ┌──────┘     └──────┐
              ▼                    ▼
        ┌─────────┐         ┌──────────────┐
        │  File   │ leaf    │  Directory   │ composite
        │ content │         │ children: Map│
        │ write() │         │ add / remove │
        │ append()│         │ get / contains│
        └─────────┘         └──────────────┘

                ┌──────────────────┐
                │ FileSystem       │ engine
                │  root             │
                │  current          │
                │  resolve(path)    │
                │  resolveParent()  │
                │  changeDirectory()│
                │  pwd()            │
                └──────────────────┘

                ┌──────────────────┐
                │ Command          │ interface
                │  execute(args,fs) │
                └────────┬─────────┘
                         │
       ┌────┬────┬────┬──┴──┬────┬────┐
       ▼    ▼    ▼    ▼     ▼    ▼    ▼
   Mkdir Touch Cd  Ls   Cat Echo Pwd
                              │
                              └── EchoCommand handles ">" / ">>"

                ┌──────────────────┐
                │ Shell            │
                │  commands: Map    │
                │  runREPL()        │
                └──────────────────┘

                ┌──────────────────┐
                │ LsFormatter      │ Strategy
                │  format(nodes)    │
                │  Simple / Detailed│
                └──────────────────┘
```

**Reading the diagram.** Three layers:

- **Tree layer** (FileSystemNode → File / Directory): Composite.
- **Engine layer** (FileSystem): owns root + current dir, resolves
  paths.
- **Shell layer** (Command + Shell): user-facing verbs.

## Chapter 5 — Composite pattern in action

```java
public abstract class FileSystemNode {
    protected final String name;
    protected FileSystemNode parent;
    public abstract boolean isDirectory();
    // ...
}

public class File extends FileSystemNode {
    private final StringBuilder content = new StringBuilder();
    public boolean isDirectory() { return false; }
    public void write(String text) { content.setLength(0); content.append(text); }
    public void append(String text) { content.append(text); }
    public String getContent() { return content.toString(); }
}

public class Directory extends FileSystemNode {
    private final Map<String, FileSystemNode> children = new LinkedHashMap<>();
    public boolean isDirectory() { return true; }
    public void add(FileSystemNode node) {
        node.parent = this;
        children.put(node.name, node);
    }
    public FileSystemNode get(String name) { return children.get(name); }
    public boolean contains(String name) { return children.containsKey(name); }
}
```

**Polymorphism**: code walks the tree without asking "is this a
file?". Where the type does matter (you can't `cd` into a file),
`isDirectory()` gives the answer.

## Chapter 6 — Path resolution (the heart)

```java
public FileSystemNode resolve(String path) {
    if (path == null || path.isEmpty()) return current;
    FileSystemNode node = path.startsWith("/") ? root : current;
    for (String part : path.split("/")) {
        if (part.isEmpty() || part.equals(".")) continue;
        if (part.equals("..")) {
            node = (node.getParent() != null) ? node.getParent() : node;
        } else if (node instanceof Directory) {
            FileSystemNode child = ((Directory) node).get(part);
            if (child == null) return null;
            node = child;
        } else {
            return null;  // tried to descend into a file
        }
    }
    return node;
}
```

**Three subtleties:**

1. **Empty segments skipped** (`/home//alice` works).
2. **`..` at root stays at root** (no crash).
3. **Descending into a file fails** (returns null, not garbage).

### 6.1 The `resolveParent` and `ParentRef`

For creation commands (`mkdir`, `touch`, `echo >`), we need
"parent directory + leaf name":

```java
public class ParentRef {
    final Directory directory;
    final String name;
    ParentRef(Directory d, String n) { directory = d; name = n; }
}

public ParentRef resolveParent(String path) {
    int lastSlash = path.lastIndexOf('/');
    String name, parentPath;
    if (lastSlash < 0) { name = path; parentPath = "."; }
    else if (lastSlash == 0) { name = path.substring(1); parentPath = "/"; }
    else { name = path.substring(lastSlash + 1); parentPath = path.substring(0, lastSlash); }
    FileSystemNode parent = resolve(parentPath);
    if (parent == null || !parent.isDirectory()) return null;
    return new ParentRef((Directory) parent, name);
}
```

**The typed `ParentRef` replaces an `Object[]`** — clean, no
casts.

## Chapter 7 — Command pattern in action

```java
public interface Command {
    String execute(String[] args, FileSystem fs);
}

public class MkdirCommand implements Command {
    public String execute(String[] args, FileSystem fs) {
        if (args.length == 0) return "mkdir: missing operand";
        StringBuilder errors = new StringBuilder();
        for (String path : args) {
            ParentRef result = fs.resolveParent(path);
            if (result == null) {
                errors.append("mkdir: cannot create '").append(path)
                      .append("': No such file or directory\n");
                continue;
            }
            if (result.directory.contains(result.name)) {
                errors.append("mkdir: cannot create '").append(path)
                      .append("': File exists\n");
                continue;
            }
            result.directory.add(new Directory(result.name));
        }
        return errors.toString().stripTrailing();
    }
}
```

**Notice the command pattern**:
- `Command` interface — one method.
- Implementation per verb (`mkdir`, `touch`, `cd`, etc.).
- **Commands return strings**, don't print. **Testable, pipeable.**

A `Shell` holds `Map<String, Command>` and dispatches by name:

```java
public class Shell {
    private final FileSystem fs;
    private final Map<String, Command> commands = Map.of(
        "mkdir", new MkdirCommand(),
        "touch", new TouchCommand(),
        "cd", new CdCommand(),
        "ls", new LsCommand(),
        "cat", new CatCommand(),
        "echo", new EchoCommand(),
        "pwd", new PwdCommand()
    );

    public void runREPL() {
        Scanner sc = new Scanner(System.in);
        while (true) {
            System.out.print(fs.pwd() + " $ ");
            String line = sc.nextLine().trim();
            if (line.equals("exit")) break;
            String[] tokens = line.split("\\s+");
            Command cmd = commands.get(tokens[0]);
            String[] args = Arrays.copyOfRange(tokens, 1, tokens.length);
            System.out.println(cmd != null
                ? cmd.execute(args, fs)
                : tokens[0] + ": command not found");
        }
    }
}
```

**Adding `rm`** = one new class registered in the shell. Nothing
else changes. **The Command pattern lets the shell stay closed
to modification while open to extension.**

## Chapter 8 — Strategy for `ls`

```java
public interface LsFormatter {
    String format(List<FileSystemNode> nodes);
}

public class SimpleLsFormatter implements LsFormatter {
    public String format(List<FileSystemNode> nodes) {
        return nodes.stream().map(FileSystemNode::getName)
            .collect(Collectors.joining("  "));
    }
}

public class DetailedLsFormatter implements LsFormatter {
    public String format(List<FileSystemNode> nodes) {
        return nodes.stream()
            .map(n -> String.format("%s %8d %s",
                n.isDirectory() ? "d" : "-",
                n.isDirectory() ? 0 : ((File)n).getContent().length(),
                n.getName()))
            .collect(Collectors.joining("\n"));
    }
}
```

`LsCommand` picks a formatter based on flags. **Same data,
different presentation** — exactly what Strategy is for.

## Chapter 9 — Tests

| Scenario | Assertion |
|---|---|
| `mkdir /home/alice` | Tree has `/home/alice/` |
| `cd /home/alice; pwd` | Returns `/home/alice` |
| `cd /nonexistent` | "No such file or directory" |
| `cd /home/alice/notes.txt` | "Not a directory" |
| `echo "hello" > a.txt; cat a.txt` | Returns `hello` |
| `echo " world" >> a.txt; cat a.txt` | Returns `hello world` |
| `ls -l /home` | Shows directory listing in detail format |

## Chapter 10 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Composite tree | Recursion-natural; clean | Deep-tree stack depth |
| Command per verb | Isolated; testable | Many tiny classes |
| Strategy for `ls` | New formats without branching | One more interface |
| `ParentRef` vs `Object[]` | Typed; no casts | One trivial class |
| Commands return strings | Pipeable, testable | Slight extra memory |

# Part III — Scaling to a Distributed Store (S3 / HDFS)

## Chapter 11 — From in-memory tree to S3

The LLD is an in-memory FS. The distributed-systems version is
**object storage** (S3, GCS, HDFS) — petabytes of data spread
across thousands of machines.

### 11.1 What changes
- Petabytes of data, billions of objects.
- Durability beyond a single disk's failure.
- **Eventually consistent typical** (modern S3 is
  read-after-write).
- A **flat keyspace** (object keys), not a real tree —
  directories are prefixes.

### 11.2 Architecture
```text
                    ┌──────────────┐
   client ─PUT/GET─▶│ API gateway  │
                    └──────┬───────┘
                ┌──────────┴──────────┐
                ▼                     ▼
       ┌──────────────────┐  ┌──────────────────┐
       │ Metadata service │  │ Storage node     │
       │ (key → location) │  │ cluster          │
       └──────┬───────────┘  │ (chunks of data) │
              │              └──────────────────┘
              ▼
       ┌──────────────────┐
       │ Metadata DB      │  (Spanner / Cassandra)
       └──────────────────┘
```

Two systems, separated:
- **Metadata**: object key → location of its chunks.
- **Data**: actual bytes, replicated 3× or erasure-coded.

### 11.3 The interesting problems

**Durability via erasure coding.** Reed-Solomon: K data chunks + M
parity chunks. Any K of K+M can reconstruct. (K=10, M=4) tolerates
4 chunk losses at 1.4× storage overhead — vs 3× for replication.

**Directory listing isn't real.** Listing "directory" `photos/2026/`
means scanning all keys with that prefix. The metadata DB indexes
by key (sorted index), so prefix scans are cheap.

**Consistency.** S3 moved to strong read-after-write in 2020 by
making the **metadata layer linearizable on key** while the data
layer was already strongly consistent within a write.

### 11.4 The Composite/Command patterns at scale

- **Composite** survives: each "directory" is an in-memory iterator
  over matching keys; recursion still walks parents.
- **Command** survives in the client SDK: `mkdir`, `cp`, `ls`,
  `mv` are client-side commands that translate to metadata + data
  operations.

What changes: the **metadata service** owns the tree state;
clients are stateless.

## Chapter 12 — Wrap-up

**What survives**: the Composite + Command patterns. Both work
client-side; the tree state moves to a centralized metadata layer.

## Chapter 13 — Revision card

<div class="revision" markdown="1">

**Revision card — In-Memory File System**

**LLD**
- **Composite** for file/directory tree.
- **Command** for shell verbs; one class per command.
- **Strategy** (`LsFormatter`) for `ls` output.
- `resolve(path)` walks the tree; `resolveParent(path)` returns
  a typed `ParentRef` for creation commands.
- Commands return strings (testable).

**Scale-up (distributed FS)**
- **Metadata vs data, separated.**
- **Flat keyspace + prefix index** replaces the tree at scale.
- **Erasure coding** (K+M) for cold storage; replication for hot.
- **Composite / Command** patterns persist on the client side.

**Hard parts**: path resolution; preserving Composite + Command
clarity as it scales.

</div>

## Chapter 14 — Elevator pitch

> *"A Composite-pattern tree of FileSystemNodes (File leaves,
> Directory composites); a FileSystem engine that owns the root
> and current directory, resolving paths through the tree.
> Shell verbs are Command-pattern classes registered in a map;
> `ls` uses a Strategy for output format. At distributed scale,
> the tree becomes metadata in a centralized service; data
> goes to object storage with erasure coding; the Composite +
> Command patterns persist on the client side."*
