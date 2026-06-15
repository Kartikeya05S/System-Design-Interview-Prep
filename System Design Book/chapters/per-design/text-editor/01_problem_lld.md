<div class="title-page">
<div class="title">Text Editor with Undo/Redo</div>
<div class="subtitle">A Complete System Design — LLD + Scaling to Collaborative Editing</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

The textbook problem for **Command + Memento** — two patterns
that play together better than either alone. Every text editor,
every Photoshop, every IDE undo button is some version of this
design. The interview pivot is almost always **"now add undo"**.

# Part I — The Problem

## Chapter 1 — What we're building

```text
doc = "hello"
insert("!", 5) → "hello!"
undo()         → "hello"
redo()         → "hello!"
replace(0, 5, "Hi") → "Hi!"
undo()              → "hello!"
type "x" anywhere → redo line cleared
```

Edits are reversible; the user can step back through history.

## Chapter 2 — Requirements

### Functional
- Document with a text buffer.
- Three commands: **insert(text, pos)**, **delete(start, end)**,
  **replace(start, end, text)**.
- **Undo** the last action.
- **Redo** the last undone action.
- After a new action, the redo stack is **cleared**.

### Non-functional
- **O(undo)** = O(size of the change), not O(doc size).
- **Bounded undo stack** in production.

### Out of scope
- Real-time multi-user collab (covered in scale-up).
- Server persistence.

## Chapter 3 — One sentence

> *"Command + Memento: each user action is a Command with
> `execute` and `undo`; per-command Memento remembers the
> minimum to reverse; Editor holds two stacks; a new action
> clears the redo stack."*

# Part II — Low-Level Design

## Chapter 4 — The class diagram

```text
                ┌──────────────────────┐
                │ Document             │
                │  StringBuilder buffer │
                │  insert(pos, text)    │
                │  delete(start, end)   │
                │  replace(start,end,t) │
                │  substring(start,end) │
                └──────────────────────┘

                ┌──────────────────────┐
                │ Command (interface)  │
                │  execute(doc)         │
                │  undo(doc)            │
                └──────┬───────────────┘
                       │
            ┌──────────┼──────────┐
            ▼          ▼          ▼
       Insert     Delete      Replace
       Command    Command     Command
                  (has memento) (has memento)

                ┌──────────────────────┐
                │ Editor               │
                │  doc                  │
                │  undoStack: Deque     │
                │  redoStack: Deque     │
                │  ─────                │
                │  execute(cmd)         │
                │  undo() / redo()      │
                └──────────────────────┘
```

## Chapter 5 — The Command + Memento

```java
public interface Command {
    void execute(Document doc);
    void undo(Document doc);
}

public class InsertCommand implements Command {
    private final int position;
    private final String text;
    // No memento needed: undo = delete(position, position + text.length())

    public void execute(Document doc) { doc.insert(position, text); }
    public void undo(Document doc) { doc.delete(position, position + text.length()); }
}

public class DeleteCommand implements Command {
    private final int start, end;
    private String deletedText;          // ← the Memento

    public void execute(Document doc) {
        deletedText = doc.substring(start, end);   // remember before
        doc.delete(start, end);
    }
    public void undo(Document doc) { doc.insert(start, deletedText); }
}

public class ReplaceCommand implements Command {
    private final int start, end;
    private final String newText;
    private String oldText;              // ← memento

    public void execute(Document doc) {
        oldText = doc.substring(start, end);
        doc.replace(start, end, newText);
    }
    public void undo(Document doc) {
        doc.replace(start, start + newText.length(), oldText);
    }
}
```

**Per-command Memento.** `InsertCommand` needs none (parameters
encode the reversal). `Delete` and `Replace` remember the removed
text.

**Memory cost**: O(action size), not O(doc size). Undoing a 1MB
document with 1000 actions costs the sum of the action sizes, not
1 GB.

## Chapter 6 — The Editor (Invoker)

```java
public class Editor {
    private final Document doc;
    private final Deque<Command> undoStack = new ArrayDeque<>();
    private final Deque<Command> redoStack = new ArrayDeque<>();

    public void execute(Command cmd) {
        cmd.execute(doc);
        undoStack.push(cmd);
        redoStack.clear();    // new action invalidates redo line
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

**Two production-grade details:**

1. **`redoStack.clear()` on new action** — once you type, the
   future you abandoned is gone. Behaves like every real editor.

2. **Bounded undo stack** (e.g., 1000 actions) in production —
   anything older drops off.

## Chapter 7 — Macro commands (the natural extension)

A "find and replace all" is N replacements as a single undoable
action. **Composite Command pattern**:

```java
public class MacroCommand implements Command {
    private final List<Command> subs;
    public void execute(Document d) {
        for (Command c : subs) c.execute(d);
    }
    public void undo(Document d) {
        // Reverse order: undo last sub-command first
        for (int i = subs.size() - 1; i >= 0; i--) subs.get(i).undo(d);
    }
}
```

Same `Command` interface — the editor can't tell the difference
between a single action and a macro.

## Chapter 8 — Tests

| Scenario | Assertion |
|---|---|
| insert then undo | Doc reverts |
| delete then undo | Deleted text restored |
| Multiple undos | Each step reverses |
| Undo then redo | Action reapplied |
| New action after undo | Redo stack cleared |
| Macro of 5 inserts then undo | All 5 reversed in reverse order |

## Chapter 9 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Command + per-command Memento | Cheap undo; O(action size) | One class per command type |
| Stack-based undo/redo | Simple, intuitive | No branching history |
| `redoStack.clear()` on new action | Behaves like every real editor | Lose redo line on accidental keypress |
| Bounded stack | Cap memory | Very old undo unavailable |

# Part III — Scaling to Collaborative Editing

## Chapter 10 — From single-user to Google Docs

Google Docs, Notion, Figma, Linear — N concurrent editors with no
central authority. The classic question: **CRDT or OT?**

### 10.1 The two approaches

| | OT (Operational Transformation) | CRDT (RGA / Logoot / etc.) |
|---|---|---|
| **Idea** | Transform concurrent ops against each other | Design ops so concurrent ones commute by construction |
| **Server role** | Mandatory — central transformer | Optional — peers can converge directly |
| **Maturity** | Older; Google Docs originally used it | Newer; Figma, Notion, Linear use CRDT variants |
| **Complexity** | Notoriously subtle | Mathematically cleaner; more per-char memory |
| **Offline** | Difficult | Natural |

**Default modern choice: CRDT.**

### 10.2 Why text editing is hard with CRDTs

In a string CRDT, "insert 'X' at position 10" is wrong — both
editors may have a different "position 10" after their concurrent
edits.

Instead, every character has a **stable identifier** (often a
fractional position between its neighbors). Insertions reference
identifiers, not indices. The string is rebuilt by sorting
identifiers.

### 10.3 Per-user undo lives client-side

The subtle point: the LLD's undo-stack design **survives unchanged
on each client**:

- Each user's commands go onto **their own** undo stack.
- `Ctrl+Z` undoes *your* last action, even if a teammate edited.
- In a CRDT, "undo" emits the **inverse operation** — which the
  teammates see as a new edit, not a reversion.

### 10.4 Architecture

```text
   editor ── WebSocket ──▶ ┌──────────────────┐
                            │ Realtime gateway │
                            └────┬─────────────┘
                                 │ ops
                                 ▼
                      ┌────────────────────────┐
                      │ Doc service (actor per │
                      │  document; OT or CRDT) │
                      └──────┬─────────────────┘
                              │ snapshot + op log
                              ▼
                      ┌────────────────────────┐
                      │ Doc storage (snapshot  │
                      │ + operation log)       │
                      └────────────────────────┘
```

Same actor-per-document pattern as Chess/TTT. Operational log +
periodic snapshots for cheap reload.

## Chapter 11 — Wrap-up

**What survives**: the Command + Memento undo design lives
client-side. The document model becomes a CRDT, but each user's
undo stack is unchanged.

## Chapter 12 — Revision card

<div class="revision" markdown="1">

**Revision card — Text Editor**

**LLD**
- **Command + per-command Memento**.
- `InsertCommand` needs no memento; `Delete` / `Replace`
  remember the removed text.
- Editor holds **two stacks**; new action clears redo.
- **MacroCommand** (Composite Command) for find-replace-all.
- **Bounded stack** in production.

**Scale-up (collaborative editing)**
- **CRDT** (or OT) for the document model.
- **Actor per document** on consistent-hashed cluster.
- **Op log + periodic snapshots** for cheap reload.
- **Per-user undo lives on the client**; LLD's stacks unchanged.

**Hard part**: undo cost = O(action), not O(doc). Solved by
per-command Memento.

</div>

## Chapter 13 — Elevator pitch

> *"Each user action is a Command with `execute` and `undo`;
> per-command Memento holds the minimum to reverse (Insert
> needs none; Delete/Replace remember removed text). Editor
> holds two stacks; a new action clears the redo stack.
> MacroCommand (Composite Command) makes find-replace-all
> one undoable action. At collab scale, the document becomes a
> CRDT (or OT); per-user undo stacks live client-side
> unchanged."*
