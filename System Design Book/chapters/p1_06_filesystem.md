# In-Memory File System

A Unix-style file system, in memory, driven by a tiny shell: `mkdir`, `touch`,
`cd`, `ls`, `pwd`, `cat`, `echo` with redirects. Two patterns earn their keep
here: **Composite** for the file/directory tree, and **Command** for the
shell.

## Requirements

- A **tree** of nodes — files (leaves) and directories (composites).
- Standard commands: `pwd`, `cd`, `ls` (with `-l` long format), `mkdir`,
  `touch`, `cat`, `echo` (with `>` write and `>>` append redirects).
- **Absolute and relative paths**: `/home/alice`, `../docs`, `.`.
- A simple shell REPL.

## The hard part

Two distinct ones:

1. **Path resolution.** Walking `..` and `.` from a current working
   directory, including the edge cases (`cd /`, `mkdir /etc/foo/bar` when
   `/etc/foo` doesn't exist, `cd file.txt` when the target is a file).
2. **A clean command vocabulary**, so adding `rm` later doesn't require
   editing the shell.

## Design

| Class | Role |
|---|---|
| `FileSystemNode` (abstract) | Either a file or a directory; has a name + parent. |
| `File` | Leaf node; holds bytes / text. |
| `Directory` | Composite node; map of name → child. |
| `FileSystem` | The "engine": owns the root, current dir, `resolve`/`resolveParent`. |
| `ParentRef` | Small typed holder `(Directory, name)` for creation ops. |
| `Command` interface + concrete commands | One class per command: `MkdirCommand`, `TouchCommand`, … |
| `Shell` | Reads input lines, dispatches to commands. |
| `LsFormatter` (+ `SimpleLsFormatter`, `DetailedLsFormatter`) | Strategy for `ls` output. |

<pre class="diagram">
                          ┌───────────────────┐
                          │  FileSystemNode   │  (abstract)
                          └───────┬───────────┘
                       ┌──────────┴──────────┐
                       ▼                     ▼
                   ┌────────┐          ┌─────────────┐
                   │  File  │          │  Directory  │  ←─── Map<name, child>
                   └────────┘          └─────────────┘
                          ▲                 ▲
                          └──── Composite pattern ────┘

   Shell ─▶ Command (interface)
              ├── MkdirCommand
              ├── TouchCommand
              ├── CdCommand
              ├── LsCommand   ── uses LsFormatter (Strategy)
              ├── CatCommand
              ├── EchoCommand
              └── PwdCommand
</pre>

## Pattern: Composite + Command

**Composite.** `Directory` *is-a* `FileSystemNode` and *has-many*
`FileSystemNode`. Path traversal walks the tree without caring which kind
each segment is, except at the final step ("you can `cd` into a directory
but not a file").

**Command.** Each shell command is a class that implements
`String execute(String[] args, FileSystem fs)`. The shell looks up the
command name in a map and invokes it — it has no idea what each command
does. Adding `rm` is one new class registered in the shell; nothing else
changes.

## Path resolution

The heart of the system. From the repo:

```java
FileSystemNode resolve(String path) {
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

Three subtleties:

- **Empty segments are skipped** (`/home//alice` works).
- **`..` at root stays at root** (no crash).
- **Descending into a file fails** (returns null, not garbage).

`resolveParent(path)` returns a `ParentRef(directory, leafName)` for creation
commands (`mkdir`, `touch`, `echo >`). It replaces an earlier `Object[]`
return — a small but typical "code smell" interviewers love to flag.

## A command in full

`MkdirCommand` shows the shape of every command:

```java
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

Note: the command produces **output as a return value**, not a `println`.
That makes commands testable and lets the shell pipeline them later (`|`).

## The `ls -l` strategy

`ls` has at least two output formats: simple (one name per line) and detailed
(permissions, size, mtime). Different *behavior for the same data* — exactly
what Strategy is for:

```java
interface LsFormatter { String format(List<FileSystemNode> nodes); }
class SimpleLsFormatter   implements LsFormatter { ... }
class DetailedLsFormatter implements LsFormatter { ... }
```

`LsCommand` picks the formatter from its flags. Adding `ls --color` is a new
formatter, not a new branch in an `if/else`.

## What's deliberately out of scope

- **Permissions / users / groups.** A separate axis; could be added with an
  `AccessControl` interface on nodes.
- **Inode-style hard links.** Would push `FileSystemNode` to be reference-
  counted; mention as a real-FS concern.
- **Streaming/large files.** Files in memory have bytes; in the real FS
  you'd swap to an inode + blocks.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Composite tree | Recursion-natural; clean | Watch deep-tree stack depth |
| Command per file | New commands are isolated | Many tiny classes |
| Strategy for `ls` | New formats with no branching | One more interface |
| `ParentRef` over `Object[]` | Typed, no casting | One trivial class |

<div class="revision" markdown="1">

**Revision card — In-Memory File System**

- **Composite** for file/directory tree; **Command** for shell verbs;
  **Strategy** for `ls` formatting.
- `resolve(path)` walks the tree handling `.`, `..`, abs/rel; returns null
  on missing or "descend-into-file" cases.
- `resolveParent(path)` returns `ParentRef(directory, leafName)` for
  creation ops — replaces the `Object[]` smell.
- Commands **return strings** (testable, pipeable) instead of printing.

</div>
