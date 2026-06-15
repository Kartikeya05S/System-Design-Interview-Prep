<div class="title-page">
<div class="title">Tic-Tac-Toe</div>
<div class="subtitle">A Complete System Design — LLD + Scaling to Multiplayer</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

The smallest legitimate LLD. Many interviewers open with it. The
trap is treating it as "just nested arrays" and missing the chance
to model it as real software. The interview win is **a model that
generalizes** — N×N with K-in-a-row.

# Part I — The Problem

## Chapter 1 — What Tic-Tac-Toe is

3×3 board; X and O alternate; first to get 3-in-a-row (row,
column, diagonal) wins; full board = draw.

## Chapter 2 — Requirements

### Functional
- 3×3 board.
- Two players: X then O alternating.
- Mark a cell on your turn.
- Win on 3-in-a-row; draw on full board.
- Reject moves on occupied or out-of-bounds cells.

### Non-functional
- **Generalizes to N×N with K-in-a-row** (Gomoku, Connect-Four-ish).
- Strategy pattern for win-check.

### Out of scope
- AI opponent (minimax).
- Network play (covered in scale-up).

## Chapter 3 — One sentence

> *"N×N Tic-Tac-Toe with K-in-a-row win condition; a
> `WinStrategy` interface for the win check; O(K) line-check
> from the last move, not O(N²) full-board scan."*

# Part II — Low-Level Design

## Chapter 4 — Why model it as N×N K-in-a-row

A hardcoded 9-cell model is short-sighted. The interview win is
modeling it as **any N×N board with K-in-a-row** — then:
- Gomoku (15×15, K=5) is the same code with parameters.
- Connect Four (6×7, K=4 with gravity) is a small variant.

## Chapter 5 — The class diagram

```text
                ┌──────────────────────┐
                │ Game                 │
                │  board                │
                │  players (queue)      │
                │  status               │
                │  winStrategy          │
                │  ─────                │
                │  play()               │
                │  takeTurn(player)     │
                │  applyMove(p, m)      │
                └──────┬───────────────┘
                       │
       ┌───────────────┼────────────────┐
       ▼               ▼                ▼
   ┌──────┐      ┌──────────┐    ┌──────────────┐
   │Board │      │ Player   │    │ WinStrategy  │
   │ N×N  │      │ name     │    │  check(board,│
   │ Symbol[][]  │ symbol   │    │   lastMove)  │
   │ set/get/    └──────────┘    └──────────────┘
   │ isFull              │
   └──────┘              │
                         ▼
                  RowsColsDiagWinStrategy (impl)
                    O(K) check from lastMove
```

## Chapter 6 — The Symbol + Move

```java
public enum Symbol { EMPTY, X, O }
public class Move {
    final Player player; final int row; final int col;
}

public class Board {
    private final int n;
    private final Symbol[][] cells;

    public Board(int n) {
        this.n = n;
        cells = new Symbol[n][n];
        for (int i = 0; i < n; i++) Arrays.fill(cells[i], Symbol.EMPTY);
    }

    public boolean isEmpty(int r, int c) { return cells[r][c] == Symbol.EMPTY; }
    public Symbol get(int r, int c) { return cells[r][c]; }
    public void set(int r, int c, Symbol s) { cells[r][c] = s; }
    public boolean isFull() {
        for (Symbol[] row : cells)
            for (Symbol s : row)
                if (s == Symbol.EMPTY) return false;
        return true;
    }
}
```

## Chapter 7 — The win-check strategy (the smart bit)

A naive check scans the whole board after every move — O(N²).
**A smart check looks at the 4 lines through `lastMove` — O(K)**.

```java
public interface WinStrategy {
    Optional<Symbol> check(Board board, Move lastMove);
}

public class RowsColsDiagWinStrategy implements WinStrategy {
    private final int k;
    public RowsColsDiagWinStrategy(int k) { this.k = k; }

    public Optional<Symbol> check(Board b, Move m) {
        Symbol s = b.get(m.row, m.col);
        // Four directions through (row, col)
        int[][] dirs = {{0,1}, {1,0}, {1,1}, {1,-1}};
        for (int[] d : dirs) {
            int count = 1
                + walk(b, m.row, m.col,  d[0],  d[1], s)
                + walk(b, m.row, m.col, -d[0], -d[1], s);
            if (count >= k) return Optional.of(s);
        }
        return Optional.empty();
    }

    private int walk(Board b, int r, int c, int dr, int dc, Symbol s) {
        int count = 0, n = b.size();
        r += dr; c += dc;
        while (r >= 0 && r < n && c >= 0 && c < n && b.get(r, c) == s) {
            count++; r += dr; c += dc;
        }
        return count;
    }
}
```

**O(K) per move, not O(N²)**. Generalizes immediately to N×N with
K-in-a-row.

## Chapter 8 — The Game loop

```java
public class Game {
    public void play() {
        while (status == GameStatus.RUNNING) {
            Player p = players.poll();
            Move m = p.nextMove();
            if (!board.isEmpty(m.row, m.col)) {
                // reject; same player tries again
                continue;
            }
            board.set(m.row, m.col, p.getSymbol());
            Optional<Symbol> winner = winStrategy.check(board, m);
            if (winner.isPresent()) {
                status = GameStatus.WON;
                this.winner = playerOf(winner.get());
                return;
            }
            if (board.isFull()) {
                status = GameStatus.DRAW;
                return;
            }
            players.add(p);   // back to queue (next player goes)
            // Actually: next player. Since we polled p and didn't return
            // p to queue immediately, the next poll is the other player.
        }
    }
}
```

Same queue rotation pattern as Snake & Ladder. Clean.

## Chapter 9 — Tests

| Scenario | Assertion |
|---|---|
| X wins on a row | Winner = X |
| X wins on diagonal | Winner = X |
| Full board no winner | DRAW |
| Move on occupied cell | Rejected; same player retries |
| 5×5 with K=4 | Same code, different params |

## Chapter 10 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| WinStrategy interface | Variants drop in; testable | One interface |
| O(K) line-check from last move | Fast on large boards | Slightly more code than full scan |
| N×N + K | Generalizes Gomoku / Connect-Four-ish | A few more params |

# Part III — Scaling to Multiplayer

## Chapter 11 — Architecture

Same shape as Snake & Ladder at scale:
- WebSocket gateway per region.
- Actor-per-game (consistent-hashed by `roomId`).
- Server-authoritative moves (validated with `winStrategy.check`).
- Matchmaking queue (Redis ZSET keyed by ELO).

The LLD's `WinStrategy` lives inside the actor; moves are
validated server-side. Clients never decide winners — that's how
you prevent cheating.

### 11.1 ELO update post-game

Kafka consumer of `game_ended` events; CAS on player ratings.

### 11.2 Mild anti-cheat

A TTT engine is trivial — perfect play always draws on 3×3. So
"cheating" is mostly: server moves must be server-validated. With
that, the game cannot be cheated.

## Chapter 12 — Wrap-up

**What survives**: the N×N + K-in-a-row model and `WinStrategy`.
The actor wraps it.

## Chapter 13 — Revision card

<div class="revision" markdown="1">

**Revision card — Tic-Tac-Toe**

**LLD**
- Model as **N × N with K-in-a-row**, not "9 hardcoded cells".
- **Strategy** for `WinStrategy` so variants plug in.
- **Check only the four lines through `lastMove`**, not whole
  board.
- Mention AI (minimax + α-β) and network play as extensions.

**Scale-up**
- **Actor per game** on consistent-hashed cluster.
- **Server-authoritative moves**; client never decides.
- **Matchmaking queue** by ELO.
- **ELO updater** as Kafka consumer.

**Hard part**: O(K) win check, not O(N²).

</div>

## Chapter 14 — Elevator pitch

> *"N×N board with K-in-a-row win condition; `WinStrategy`
> interface so variants (Gomoku, etc.) drop in; check the four
> lines through the last move (O(K), not O(N²)). At
> multiplayer scale, actor per game on consistent-hashed
> cluster; server-authoritative moves; matchmaking by ELO
> queue; ELO updates as Kafka consumer."*
