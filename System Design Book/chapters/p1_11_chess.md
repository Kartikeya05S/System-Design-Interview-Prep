# Chess

Chess is the cleanest possible vehicle for one of OOP's most-quoted lessons:
**polymorphism over conditionals**. Six piece types, each with a distinct
movement rule. The naive design has a giant `switch(type)`; the textbook
design has six classes that each know how to move themselves. The repo
takes the second path.

## Requirements

- An 8×8 board with the **standard starting position**.
- **Six piece types** with the correct movement rules: King, Queen, Rook,
  Bishop, Knight, Pawn.
- Turn-based play (White, then Black, ...); validate moves; allow captures.
- A simple **win condition** — capturing the opponent's king ends the game.
- Reject **illegal moves** with a reason, don't crash.

## The hard part

Layered validation, **without** a giant switch:

1. **Universal rules** (in bounds, your piece, not capturing your own).
2. **Piece geometry** (each piece's movement rule).
3. **Path clearance** for sliding pieces (Rook/Bishop/Queen).

Each layer should live in exactly one place.

## Design

| Class | Role |
|---|---|
| `Piece` (abstract) + `King`, `Queen`, `Rook`, `Bishop`, `Knight`, `Pawn` | Each implements `canMove(board, from, to)`. **Polymorphism.** |
| `Board` | 8×8 grid + `isPathClear`. Sets up the standard position. |
| `Position` | row, col. Renders as `e2` chess notation. |
| `Player`, `Color` | The two sides. |
| `ChessGame` | Turn management + layered validation; ends on king capture. |

<pre class="diagram">
                ┌──────────────────────┐
                │   Piece (abstract)   │
                │  abstract canMove(   │
                │    Board, from, to)  │
                └──────────┬───────────┘
              ┌─────┬──────┼──────┬─────┬──────┐
              ▼     ▼      ▼      ▼     ▼      ▼
            King Queen   Rook  Bishop Knight Pawn
            ┌─────┐                          ┌──────┐
            │ ±1  │     <sliding pieces      │ fwd  │
            │ any │      use Board.isPath-   │ + cap│
            │ dir │      Clear>              │ diag │
            └─────┘                          └──────┘
</pre>

## Pattern: polymorphism over conditionals

Each piece knows how it moves. The board and game logic never `switch` on
type — they ask the piece:

```java
public abstract class Piece {
    protected final Color color;
    public abstract boolean canMove(Board board, Position from, Position to);
}

public class King extends Piece {
    public boolean canMove(Board b, Position f, Position t) {
        int dr = Math.abs(t.row - f.row), dc = Math.abs(t.col - f.col);
        return dr <= 1 && dc <= 1 && (dr + dc > 0);
    }
}

public class Bishop extends Piece {
    public boolean canMove(Board b, Position f, Position t) {
        boolean diagonal = Math.abs(t.row - f.row) == Math.abs(t.col - f.col);
        return diagonal && b.isPathClear(f, t);
    }
}
```

Adding a new variant piece (e.g., Chess960's "elephant" or a fairy piece)
is **one new class**. No central `switch` to edit.

## DRY across pieces — `Board.isPathClear`

Rook, Bishop, and Queen all check "is every square between here and there
empty?". That shared geometry lives on the board, not duplicated three times:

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

`signum` returns -1 / 0 / 1, so the same loop handles straight and diagonal
lines. Knight doesn't use it (jumps).

## Layered validation in the game

```java
public boolean move(Position from, Position to) {
    if (!from.isInBounds() || !to.isInBounds())  return reject("off the board");
    Piece p = board.getPiece(from);
    if (p == null)                                return reject("no piece at " + from);
    if (p.getColor() != turn)                     return reject("it's " + turn + "'s turn");
    Piece target = board.getPiece(to);
    if (target != null && target.getColor() == turn)
        return reject("cannot capture your own piece");
    if (!p.canMove(board, from, to))              return reject(p + " cannot move there");
    if (target instanceof King)  { /* win */ }
    apply(p, from, to);
    turn = (turn == WHITE) ? BLACK : WHITE;
    return true;
}
```

Three layers visible in order: **board-level** (bounds, ownership, capture-
your-own), **piece-level** (`p.canMove`), then **outcome** (king capture
ends game). DRY because each rule lives in one place.

## What we deliberately leave out

- **Check / checkmate / stalemate.** The full rules are substantial. Win-
  on-king-capture is the standard LLD simplification. Mention check as the
  next extension: after every move, scan all enemy pieces and see if any
  can `canMove` to the same-color king's square.
- **Castling, en passant, promotion.** Mention each as a small per-piece
  rule add-on; each is one method tweak.
- **AI / engine.** Different problem entirely.

## The Pawn special-case

Pawns are the only piece whose move *changes shape based on what's on the
destination*. Forward = move (must be empty); diagonal = capture (must have
an enemy). The cleanest place to handle that is **in `Pawn.canMove`**:

```java
public boolean canMove(Board b, Position f, Position t) {
    int forward = (color == WHITE) ? -1 : 1;
    int startRow = (color == WHITE) ? 6 : 1;
    int dr = t.row - f.row, dc = t.col - f.col;

    if (dc == 0) {                                       // straight
        if (dr == forward && b.isEmpty(t)) return true;
        return dr == 2 * forward && f.row == startRow
                && b.isEmpty(t) && b.isEmpty(new Position(f.row + forward, f.col));
    }
    if (Math.abs(dc) == 1 && dr == forward) {            // diagonal capture
        Piece target = b.getPiece(t);
        return target != null && target.getColor() != color;
    }
    return false;
}
```

The piece-knows-its-own-rules principle absorbs the special case.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| One class per piece | Easy to extend; no central switch | Six small classes |
| Path clearance on Board | DRY across sliding pieces | One more board responsibility |
| Win on king capture | Simple, demonstrable | Not full chess rules |

<div class="revision" markdown="1">

**Revision card — Chess**

- **Polymorphism over conditionals**: each piece subclass owns its
  `canMove`. The game never switches on type.
- **`Board.isPathClear`** is the shared geometry for sliding pieces.
- Validation is **layered**: board (bounds, capture-own), piece (`canMove`),
  outcome (king capture = win).
- Pawn's special-cases live entirely inside `Pawn.canMove`.
- Mention check / castling / en passant as natural extensions; don't
  pre-build them.

</div>
