<div class="title-page">
<div class="title">Chess</div>
<div class="subtitle">A Complete System Design — LLD + Scaling to an Online Platform</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

Chess is the cleanest possible vehicle for **polymorphism over
conditionals**. Six piece types, each with a distinct movement
rule. The naive design has a giant `switch(type)`; the textbook
design has six classes that each know how to move themselves.

# Part I — The Problem

## Chapter 1 — What chess does

```text
e2-e4   (white pawn)
e7-e5   (black pawn)
Ng1-f3  (white knight)
...
```

A turn-based game with six piece types, each moving differently:
- **King**: one square in any direction.
- **Queen**: any number of squares straight or diagonal.
- **Rook**: any number straight.
- **Bishop**: any number diagonal.
- **Knight**: L-shape; jumps over pieces.
- **Pawn**: forward only; captures diagonally; two-step from start.

## Chapter 2 — Requirements

### Functional
- 8×8 board, standard starting position.
- Six piece types with correct rules.
- Turn-based play; capture; **simplified win** (capture king).
- Reject illegal moves.

### Non-functional
- **Polymorphism over conditionals.**
- **Layered validation** (board → piece → outcome).

### Out of scope
- Check / checkmate / castling / en passant / promotion (mention as
  extensions).
- AI engine.
- Time controls (covered in scale-up).

## Chapter 3 — One sentence

> *"Six-piece polymorphic chess model: each `Piece` subclass owns
> its `canMove` rule; the board provides `isPathClear`; the
> game enforces turn + ownership rules."*

# Part II — Low-Level Design

## Chapter 4 — The hard part

**Layered validation without a `switch(piece.getType())`:**

1. Board-level: in bounds, your piece, not capturing your own.
2. Piece-level: each piece's geometry (and path clearance for
   sliders).
3. Game-level: turn order; win on king capture.

Each layer lives in **one place**. No "if Rook then ..." anywhere.

## Chapter 5 — The class diagram

```text
                ┌──────────────────────┐
                │ Piece (abstract)     │
                │  color                │
                │  ────                 │
                │  abstract canMove(    │
                │    Board, from, to)   │
                │  abstract symbol()    │
                └────────┬─────────────┘
                         │
       ┌─────┬─────┬─────┼─────┬─────┬─────┐
       ▼     ▼     ▼     ▼     ▼     ▼
      King Queen Rook Bishop Knight Pawn

                ┌──────────────────────┐
                │ Board                │
                │  Piece[8][8] grid     │
                │  ────                 │
                │  getPiece(pos)        │
                │  isEmpty(pos)         │
                │  isPathClear(from,to) │ ← shared by sliders
                │  setupStandard()      │
                │  print()              │
                └──────────────────────┘

                ┌──────────────────────┐
                │ ChessGame            │
                │  board, players,      │
                │  turn, over           │
                │  ────                 │
                │  move(from, to)       │ ← layered validation
                └──────────────────────┘

   Color: WHITE | BLACK
   Position: row, col (0-7)
```

## Chapter 6 — Piece polymorphism

```java
public abstract class Piece {
    protected final Color color;
    public abstract boolean canMove(Board board, Position from, Position to);
    public abstract char symbol();
}

public class King extends Piece {
    public boolean canMove(Board b, Position f, Position t) {
        int dr = Math.abs(t.row - f.row), dc = Math.abs(t.col - f.col);
        return dr <= 1 && dc <= 1 && (dr + dc > 0);
    }
    public char symbol() { return 'K'; }
}

public class Rook extends Piece {
    public boolean canMove(Board b, Position f, Position t) {
        boolean straight = (f.row == t.row) || (f.col == t.col);
        return straight && b.isPathClear(f, t);
    }
}

public class Bishop extends Piece {
    public boolean canMove(Board b, Position f, Position t) {
        boolean diag = Math.abs(t.row - f.row) == Math.abs(t.col - f.col);
        return diag && b.isPathClear(f, t);
    }
}

public class Queen extends Piece {
    public boolean canMove(Board b, Position f, Position t) {
        boolean straight = (f.row == t.row) || (f.col == t.col);
        boolean diag = Math.abs(t.row - f.row) == Math.abs(t.col - f.col);
        return (straight || diag) && b.isPathClear(f, t);
    }
}

public class Knight extends Piece {
    public boolean canMove(Board b, Position f, Position t) {
        int dr = Math.abs(t.row - f.row), dc = Math.abs(t.col - f.col);
        return (dr == 2 && dc == 1) || (dr == 1 && dc == 2);
        // Knight jumps; no path check
    }
}

public class Pawn extends Piece {
    public boolean canMove(Board b, Position f, Position t) {
        int forward = (color == Color.WHITE) ? -1 : 1;
        int startRow = (color == Color.WHITE) ? 6 : 1;
        int dr = t.row - f.row, dc = t.col - f.col;

        if (dc == 0) {  // straight move
            if (dr == forward && b.isEmpty(t)) return true;
            return dr == 2 * forward && f.row == startRow
                && b.isEmpty(t) && b.isEmpty(new Position(f.row + forward, f.col));
        }
        if (Math.abs(dc) == 1 && dr == forward) {  // diagonal capture
            Piece target = b.getPiece(t);
            return target != null && target.getColor() != color;
        }
        return false;
    }
}
```

**Adding a new piece** (e.g., Chess960 elephant, Atomic chess
variants) is **one new class**. No central `switch` to edit.

## Chapter 7 — Board: shared geometry (DRY)

`Rook`, `Bishop`, `Queen` all check "is every square between here
and there empty?". Shared on the board:

```java
public boolean isPathClear(Position from, Position to) {
    int dr = Integer.signum(to.row - from.row);
    int dc = Integer.signum(to.col - from.col);
    int r = from.row + dr, c = from.col + dc;
    while (r != to.row || c != to.col) {
        if (grid[r][c] != null) return false;
        r += dr; c += dc;
    }
    return true;
}
```

**`signum` returns -1 / 0 / 1**, so the same loop handles straight
and diagonal lines. Knight doesn't use it (jumps).

## Chapter 8 — Layered validation in the game

```java
public boolean move(Position from, Position to) {
    if (!from.isInBounds() || !to.isInBounds())
        return reject("off the board");

    Piece p = board.getPiece(from);
    if (p == null)                       return reject("no piece");
    if (p.getColor() != turn)            return reject("not your turn");

    Piece target = board.getPiece(to);
    if (target != null && target.getColor() == turn)
        return reject("can't capture your own piece");

    if (!p.canMove(board, from, to))     return reject("illegal move");

    if (target instanceof King) { /* win */ }

    apply(p, from, to);
    turn = (turn == WHITE) ? BLACK : WHITE;
    return true;
}
```

**Three layers visible in order:**
1. **Board-level** (bounds, ownership, capture-your-own).
2. **Piece-level** (`p.canMove`).
3. **Outcome** (king capture ends game).

DRY because each rule lives in one place.

## Chapter 9 — Simplifications worth naming

**Win = capturing the opponent's king.** Full rules
(check/checkmate/stalemate) are substantial:
- After every move, scan all enemy pieces; if any can `canMove` to
  the king's square, it's check.
- If no legal moves can escape check, it's mate.

**Mention as extension; don't pre-build.** Castling, en passant,
promotion are similar one-method-per-rule additions.

## Chapter 10 — Tests

| Scenario | Assertion |
|---|---|
| Bishop blocked by own pawn | Rejected |
| Knight L-move | Accepted |
| Pawn two-step from start row | Accepted |
| Pawn two-step from other row | Rejected |
| Pawn captures diagonally | Accepted (enemy on target) |
| Pawn moves into occupied square | Rejected (forward) |
| Capturing own piece | Rejected |
| Capturing king | Game ends |

## Chapter 11 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| One class per piece | New variants drop in | Six small classes |
| Path clearance on Board | DRY across sliding pieces | One more board responsibility |
| Win on king capture | Simple, demonstrable | Not full chess |
| Pawn special case in `Pawn` | Encapsulated | Slightly more code per piece |

# Part III — Scaling to an Online Platform

## Chapter 12 — From single-process to Chess.com / Lichess

Tens of millions of users, hundreds of thousands of concurrent
games, ELO ratings, anti-cheat, broadcast tournaments.

### 12.1 Architecture

```text
                                    ┌──────────────────┐
   client ── WebSocket ───────────▶ │ Game gateway     │
                                    └──────┬───────────┘
                                            │
                                            ▼
                              ┌─────────────────────────┐
                              │ Game-state service      │ actor per game;
                              │  (consistent-hashed)    │ in-memory state
                              └─────┬───────────────────┘
                                    │ persists every move
                                    ▼
                              ┌────────────────────┐
                              │ Move log (Kafka)   │
                              └────┬───────────────┘
                                    │
                  ┌─────────────────┼──────────────────┐
                  ▼                 ▼                  ▼
        ┌──────────────┐  ┌──────────────┐   ┌────────────────────┐
        │ ELO updater  │  │ Anti-cheat   │   │ Spectator fan-out  │
        │ (post-game)  │  │ (real-time)  │   │ (WS broadcast)     │
        └──────────────┘  └──────────────┘   └────────────────────┘

   ┌──────────────────┐
   │ Matchmaking queue │  ELO bucket × time-control bucket
   └──────────────────┘
```

### 12.2 The interesting problems

**Actor per game.** Each game is a single-threaded actor holding
the board state. Moves enter a per-game mailbox; the actor
validates with the LLD's `ChessGame.move`. **No concurrency bugs
inside a game.**

**Time controls.** Each player has a clock. The actor tracks
`remainingTime[player]`; on a move, deducts (move-arrival-time −
last-move-time). If time hits zero, that player loses. Clock is
**server-authoritative**.

**Anti-cheat.**
- **Real-time heuristics**: moves matching top engine choices too
  often raise a flag.
- **Post-game ML**: a model trained on cheater games scores each
  finished game; high-confidence cheaters get banned.

**ELO updates.** Post-game event consumer:
```text
new_rating = old_rating + K × (result - expected)
expected = 1 / (1 + 10^((opp - my) / 400))
```

**Spectator fan-out.** Magnus stream with 100K spectators: a
separate broadcast tier maintains WebSockets; subscribes to the
game's event stream; pushes moves. **Game actor publishes once;
broadcast tier scales independently.**

### 12.3 What the LLD taught that still matters

- **Each piece's `canMove`** runs inside the actor on every server-
  side move.
- **Layered validation** runs unchanged.
- **Polymorphism over conditionals** is what makes adding
  variants cheap.

## Chapter 13 — Wrap-up

**What survives**: the piece polymorphism + layered validation.
The actor is the wrapper that makes it distributed.

## Chapter 14 — Revision card

<div class="revision" markdown="1">

**Revision card — Chess**

**LLD**
- **Polymorphism over conditionals**: each piece subclass owns
  its `canMove`.
- **`Board.isPathClear`** is shared geometry for sliding pieces.
- **Layered validation**: bounds → ownership → piece geometry →
  outcome.
- **Pawn special cases** live in `Pawn.canMove`.
- Mention check / castling / en passant as extensions.

**Scale-up (online platform)**
- **Actor per game** on consistent-hashed cluster.
- **Server-authoritative clocks** with RTT compensation.
- **Anti-cheat**: real-time flags + post-game ML on move stream.
- **ELO updater** as Kafka consumer; CAS on ratings KV.
- **Spectator fan-out** on separate tier.
- **LLD's piece polymorphism + layered validation unchanged.**

**Hard part**: avoid the giant `switch(pieceType)`. Solved by
polymorphism.

</div>

## Chapter 15 — Elevator pitch

> *"Six piece classes each owning a `canMove` rule;
> `Board.isPathClear` is shared geometry for sliders; the game
> layers validation (bounds → ownership → piece-geometry →
> outcome). Win on king capture; check/castling are noted
> extensions. At platform scale, each game is a single-
> threaded actor on a consistent-hashed cluster; server-
> authoritative clocks; anti-cheat as a Kafka consumer of the
> move stream; ELO updated post-game."*
