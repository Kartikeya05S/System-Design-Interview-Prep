# Tic-Tac-Toe

The smallest legitimate LLD. Many interviewers open with it — sometimes
because it's a warmup before a harder design, sometimes to see how clean
your modelling reflexes are on a problem with no surprises. The trap is
treating it as "just nested arrays" and missing the chance to model it as
real software.

## Requirements

- A **3×3 board**.
- Two players, **X** then **O**, alternating turns.
- A player marks an empty cell on their turn.
- The game ends when a player gets **three in a row** (row / column /
  diagonal) — they win — **or** the board fills up — it's a draw.
- Reject moves to occupied cells or out-of-bounds without crashing.

## The hard part (and the reason it's worth modelling well)

There isn't a clever algorithm. The interview win is **a model that
generalizes**: a board sized N × N with a "K in a row" win condition;
pluggable win-check strategies; multi-player extensibility. Show that the
3×3 happy path is one specialization of a clean general design.

## Design

| Class | Role |
|---|---|
| `Board` | N × N grid of `Symbol` (X / O / EMPTY). |
| `Symbol` (enum) | EMPTY, X, O. |
| `Player` | Name + assigned symbol. |
| `Move` | Player + (row, col). |
| `WinStrategy` | `check(board, lastMove) -> Optional<Symbol>` — Strategy. |
| `RowsColsDiagWinStrategy` | The standard "3 in a row" rule. |
| `Game` | Turn loop, validation, win/draw detection. |
| `GameStatus` | RUNNING / WON / DRAW. |

<pre class="diagram">
   Game.play() loop:
     while RUNNING:
        m = currentPlayer.nextMove()
        if not board.isEmpty(m.cell):           reject; same player again
        board.set(m.cell, currentPlayer.symbol)
        winSym = winStrategy.check(board, m)
        if winSym != null:         status = WON;  winner = playerOf(winSym)
        elif board.isFull():        status = DRAW
        else:                       currentPlayer = next player
</pre>

## Pattern: Strategy for the win-check

Three reasons to make `WinStrategy` pluggable:

- **Variants** are common follow-ups: "now make it 4-in-a-row on a 5×5
  board" or "Connect-Four style" or "diagonals only."
- **Optimization**: a naive check scans the whole board every move; a smart
  one only checks the four lines through `lastMove`. Same interface;
  different strategy.
- **Test surface**: you can unit-test the win rule in isolation.

```java
interface WinStrategy {
    Optional<Symbol> check(Board board, Move lastMove);
}

class RowsColsDiagWinStrategy implements WinStrategy {
    private final int k;     // win length (3 for classic Tic-Tac-Toe)
    public Optional<Symbol> check(Board b, Move m) {
        Symbol s = b.get(m.row, m.col);
        // Check each of the 4 line directions through (row, col).
        int[][] dirs = {{0,1},{1,0},{1,1},{1,-1}};
        for (int[] d : dirs) {
            int count = 1
                + walk(b, m.row, m.col,  d[0],  d[1], s)
                + walk(b, m.row, m.col, -d[0], -d[1], s);
            if (count >= k) return Optional.of(s);
        }
        return Optional.empty();
    }
}
```

That `walk` helper counts matching symbols outward in one direction.
**O(k) per move, not O(N²)** — and it generalizes to N×N boards with K
in a row trivially.

## What "10/10 simple" leaves out

- **AI opponent** (minimax with alpha-beta). A separate problem; doesn't
  belong in the LLD answer. Mention as an extension.
- **Network play**. The Snake & Ladder scale-up addendum already covers
  the actor-per-game shape; same answer here.
- **Visual rendering**. Out of scope; the model is the answer.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| `WinStrategy` interface | Variants drop in; testable | One more interface |
| O(k) line-check from last move | Fast even on large boards | Slightly more code than "scan the whole board" |
| N×N + K-in-a-row generalization | One model covers TTT, Gomoku, Connect-Four-ish | Slightly more parameters |

<div class="revision" markdown="1">

**Revision card — Tic-Tac-Toe**

- Model it as **N × N with K-in-a-row**, not "9 hardcoded cells".
- **Strategy** for `WinStrategy` so variants (and optimizations) plug in.
- **Check only the four lines through `lastMove`**, not the whole board.
- Mention AI (minimax + α-β) and network play as extensions.

</div>
