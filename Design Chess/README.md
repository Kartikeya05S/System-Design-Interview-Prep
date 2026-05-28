# Chess

Model a chess game: a board, the six piece types, and turn-based move validation.

## The interview points
- **Polymorphism over conditionals**: each piece subclass owns its movement rule via `canMove()`. The board and game logic *never* `switch` on piece type — they ask the piece. Adding a new piece = one new class (Open/Closed).
- **DRY validation split**:
  - the **piece** checks its own geometry (and path, for sliding pieces),
  - the **board** owns shared geometry (`isPathClear`, bounds),
  - the **game** owns universal rules (your turn, can't capture your own piece).
- **Sliding vs jumping**: Rook/Bishop/Queen use `board.isPathClear`; Knight jumps so it skips that check; Pawn is the special case (forward-only move, diagonal-only capture, two-step from start).

## Model
| Class | Role |
|---|---|
| `Piece` (abstract) + `King`/`Queen`/`Rook`/`Bishop`/`Knight`/`Pawn` | pieces, each with its `canMove` rule |
| `Board` | 8x8 grid, `isPathClear`, standard setup, printing |
| `Position` | a square (row/col ↔ "e2" notation) |
| `Player`, `Color` | the two sides |
| `ChessGame` | turn management + layered move validation |

## Simplification
Win = **capturing the opponent's king**. Full check / checkmate / castling /
en passant / promotion are deliberately left out so the design stays focused —
they're the natural extensions to discuss.

## Run
```bash
javac *.java && java ChessDemo
```
