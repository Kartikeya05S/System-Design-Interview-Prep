# Text Editor with Undo/Redo

The textbook problem for **Command + Memento** — two patterns that play
together better than either does alone. Every text editor, every Photoshop,
every IDE undo button is some version of this design. The interview pivot
is almost always "now add undo" — which is the whole point.

## Requirements

- A document holding text.
- Three commands: **insert(text, position)**, **delete(start, end)**,
  **replace(start, end, text)**.
- **Undo** the last action; **Redo** the last undone action.
- Undo/redo can be chained — `Ctrl+Z` ten times, then `Ctrl+Y` ten times.
- After a new action, the redo stack is cleared (no time travel).

## The hard part

Two intertwined questions:

1. **What does an action remember** so it can be reversed? The deleted
   text? The previous cursor position?
2. **How do we keep undo cheap** when the document is huge? Storing the
   whole document per action is O(N) per action.

The clean answer: **Command** captures *what was done*; **Memento** captures
*just enough to undo it*.

## Design

| Class | Role |
|---|---|
| `Document` | Holds the text. Has `insert`, `delete`, `replace`. |
| `Command` (interface) | `execute(doc)` and `undo(doc)`. **Command pattern.** |
| `InsertCommand`, `DeleteCommand`, `ReplaceCommand` | Concrete commands. Each carries its own Memento. |
| `Memento` | Per-command tiny snapshot — the *minimum* needed to reverse. |
| `Editor` | Holds undo / redo stacks; dispatches commands. |

<pre class="diagram">
   user types ─▶ Editor.execute( cmd )
                   │
                   ├─▶ cmd.execute(doc)         (applies the change)
                   ├─▶ undoStack.push(cmd)
                   └─▶ redoStack.clear()        (new action breaks the redo line)

   Ctrl+Z      ─▶ cmd = undoStack.pop()
                  cmd.undo(doc)
                  redoStack.push(cmd)

   Ctrl+Y      ─▶ cmd = redoStack.pop()
                  cmd.execute(doc)
                  undoStack.push(cmd)
</pre>

## Pattern: Command + Memento

```java
public interface Command {
    void execute(Document doc);
    void undo(Document doc);
}

public class InsertCommand implements Command {
    private final int position;
    private final String text;
    // No memento needed for insert: undo = delete(position, position+text.length)

    public InsertCommand(int position, String text) {
        this.position = position;
        this.text = text;
    }

    public void execute(Document doc) { doc.insert(position, text); }
    public void undo(Document doc)    { doc.delete(position, position + text.length()); }
}

public class DeleteCommand implements Command {
    private final int start, end;
    private String deletedText;     // ← the Memento

    public void execute(Document doc) {
        deletedText = doc.substring(start, end);     // remember before deleting
        doc.delete(start, end);
    }
    public void undo(Document doc) {
        doc.insert(start, deletedText);
    }
}

public class ReplaceCommand implements Command {
    private final int start, end;
    private final String newText;
    private String oldText;        // memento

    public void execute(Document doc) {
        oldText = doc.substring(start, end);
        doc.replace(start, end, newText);
    }
    public void undo(Document doc) {
        doc.replace(start, start + newText.length(), oldText);
    }
}
```

**The Memento is per-command** — `InsertCommand` doesn't need one (its
parameters encode the reversal). `DeleteCommand` and `ReplaceCommand`
remember the text they removed.

Total state for undo on a 1MB document with 1000 actions: roughly the
cumulative size of the *deleted regions only*, not 1GB.

## The Editor (Invoker)

```java
public class Editor {
    private final Document doc;
    private final Deque<Command> undoStack = new ArrayDeque<>();
    private final Deque<Command> redoStack = new ArrayDeque<>();

    public void execute(Command cmd) {
        cmd.execute(doc);
        undoStack.push(cmd);
        redoStack.clear();          // new action invalidates the redo line
    }

    public void undo() {
        if (undoStack.isEmpty()) return;
        Command cmd = undoStack.pop();
        cmd.undo(doc);
        redoStack.push(cmd);
    }

    public void redo() {
        if (redoStack.isEmpty()) return;
        Command cmd = redoStack.pop();
        cmd.execute(doc);
        undoStack.push(cmd);
    }
}
```

Two interview-grade details:

- **`redoStack.clear()` on a new action** is what makes undo behave like
  every real editor — once you type, the future you abandoned is gone.
- **Bounded undo stack** in production (e.g., 1000 actions) — anything
  older drops off the bottom.

## Macro commands (the natural extension)

A "find and replace all" is N replacements as a single undoable action. The
**Composite Command** pattern: one `MacroCommand` holding a list of sub-
commands, executing them in order, undoing in reverse.

```java
public class MacroCommand implements Command {
    private final List<Command> subs;
    public void execute(Document d) { for (var c : subs) c.execute(d); }
    public void undo(Document d) {
        // Reverse order: undo last sub-command first.
        for (int i = subs.size() - 1; i >= 0; i--) subs.get(i).undo(d);
    }
}
```

Same Command interface — the editor can't tell the difference between a
single-action and a macro.

## Real-time collab — the natural pivot

"Now make this Google Docs." This is where **CRDTs** or **Operational
Transformation** (OT) come in: when two users edit simultaneously, simple
"insert at position 10" doesn't work because both users had different
"position 10". The Deep Dive chapter covers CRDTs.

The local undo design holds — each user has their own undo stack — but
the document model becomes a CRDT instead of a plain string.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Command + per-command Memento | Cheap undo; O(action size), not O(doc size) | One class per command type |
| Stack-based undo/redo | Simple, intuitive | No branching history (Git-style) |
| `redoStack.clear()` on new action | Behaves like every real editor | Lose redo line on accidental keypress |
| Bounded stack | Cap memory | Very old undo unavailable |

<div class="revision" markdown="1">

**Revision card — Text Editor**

- **Command** captures *what was done*; **Memento** is the minimum to
  reverse it.
- `InsertCommand` needs no memento; `DeleteCommand` / `ReplaceCommand`
  remember the removed text.
- Editor holds **two stacks** (undo, redo); a new action **clears redo**.
- **MacroCommand** (Composite Command) makes "find-replace-all" one
  undoable action.
- Real-time collab → swap the string for a **CRDT** (see Deep Dive).

</div>
