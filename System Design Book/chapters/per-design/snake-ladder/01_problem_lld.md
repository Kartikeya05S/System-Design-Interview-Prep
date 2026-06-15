<div class="title-page">
<div class="title">Snake &amp; Ladder</div>
<div class="subtitle">A Complete System Design — LLD + Scaling to Multiplayer</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

Snake & Ladder is the **shortest LLD interview** and the perfect
warm-up. Two-to-four players, a board, a die, snakes and ladders —
nothing tricky. The interview win is **a model that generalizes**:
a board sized N×N with K-in-a-row variants; pluggable dice; a
clean game loop; the **Builder pattern** for assembling the game
with invariants.

This book takes Snake & Ladder from the LLD (the repo's
`Design Snake and Ladder/` with `Game.Builder`) to a scaled-up
real-time multiplayer platform.

# Part I — The Problem

## Chapter 1 — What Snake & Ladder actually is

A board game with rules everyone knows:

```text
1. Board with squares numbered 1 to N² (typically 100).
2. Some squares are SNAKE HEADS (slide to the tail).
3. Some squares are LADDER BOTTOMS (climb to the top).
4. Players take turns rolling a die; advance by the roll.
5. Roll a 6, get another turn.
6. Must land EXACTLY on square N² to win.
7. Overshooting forfeits the turn.
```

That's the game. Why is it asked in interviews? Because it's a
**clean model + a loop**, and how candidates structure it reveals
their OOP discipline.

## Chapter 2 — Requirements

### Functional
- **N×N board** with snakes and ladders.
- **2+ players** taking turns.
- **6-sided die** (parameterized; can be N-sided).
- **Snake / ladder transitions** apply when landing.
- **Roll 6 → extra turn.**
- **Exact landing** required on the final square.
- Track scores and winner.

### Non-functional
- **Single-process**, simple OOP.
- **Extensible**: variant boards, dice sizes, special tiles.
- **Testable**: deterministic with a seedable die.

### Out of scope
- Multiplayer over network (covered in Part III scale-up).
- Animation / UI rendering.
- AI players (mention as extension).

## Chapter 3 — One sentence

> *"A clean OOP model of Snake & Ladder using the Builder
> pattern for game setup with invariants, a polymorphic
> `BoardEntity` for snake/ladder transitions, and a tight game
> loop with extra-turn-on-six handling."*

# Part II — Low-Level Design

## Chapter 4 — The six-step playbook

1. **Scope.** Single-process. Board, snakes/ladders, players, die,
   game loop.
2. **Nouns.** `Game`, `Builder` (inner class), `Board`,
   `BoardEntity` (abstract), `Snake`, `Ladder`, `Player`, `Dice`,
   `GameStatus`.
3. **Behaviors.** `game.play()` runs the loop until someone wins.
4. **Pattern.** **Builder** for game construction with invariants.
5. **API.** Construction via builder; `game.play()`.
6. **Hard part.** Honestly nothing — clean modeling is the test.

## Chapter 5 — The class diagram

```text
            ┌──────────────────────┐
            │ Game.Builder         │
            │  .setBoard(size, ents)│
            │  .setPlayers(names)   │
            │  .setDice(dice)       │
            │  .build()             │ ← validates invariants
            └──────────┬───────────┘
                       │ produces
                       ▼
            ┌──────────────────────┐
            │ Game                 │
            │  board               │
            │  players (queue)     │
            │  dice                │
            │  status              │
            │  winner              │
            │  ─────               │
            │  play()              │
            │  takeTurn(player)    │
            └──────┬───────────────┘
                   │
       ┌───────────┼──────────────┐
       ▼           ▼              ▼
   ┌──────┐   ┌────────┐    ┌────────────┐
   │Board │   │ Player │    │ Dice       │
   │ size │   │ name   │    │ faces      │
   │ ents │   │ pos    │    │ roll()     │
   └──┬───┘   └────────┘    └────────────┘
      │
      ▼
   ┌──────────────────────┐
   │ BoardEntity (abstract)│
   │  start, end            │
   └────────┬───────────────┘
            ├── Snake (end < start)
            └── Ladder (end > start)
```

**Reading the diagram.** Six classes, one inner Builder.

- **Builder** validates invariants on `build()` (≥ 2 players;
  no snake-head equals another tail; no overlapping entities).
- **Game** owns the loop.
- **Board** owns size + the `BoardEntity` map.
- **Player** holds name + position.
- **Dice** is parameterized.
- **BoardEntity** is the polymorphic abstraction — `Snake` and
  `Ladder` differ only in `end < start` vs `end > start`.

## Chapter 6 — The Builder pattern in action

```java
public class Game {
    private final Board board;
    private final Queue<Player> players;
    private final Dice dice;
    private GameStatus status = GameStatus.NOT_STARTED;
    private Player winner;

    private Game(Builder b) {
        this.board = b.board;
        this.players = new LinkedList<>(b.players);
        this.dice = b.dice;
    }

    public static class Builder {
        private Board board;
        private List<Player> players = new ArrayList<>();
        private Dice dice;

        public Builder setBoard(int size, List<BoardEntity> entities) {
            this.board = new Board(size, entities);
            return this;
        }

        public Builder setPlayers(List<String> names) {
            for (String n : names) players.add(new Player(n));
            return this;
        }

        public Builder setDice(Dice dice) { this.dice = dice; return this; }

        public Game build() {
            if (board == null) throw new IllegalStateException("Board required");
            if (players.size() < 2)
                throw new IllegalStateException("At least 2 players required");
            if (dice == null) throw new IllegalStateException("Dice required");
            return new Game(this);
        }
    }
}
```

**Three things to call out:**

1. **Fluent setters.** `new Builder().setBoard(...).setPlayers(...).setDice(...).build()`.
2. **Validation in `build()`.** Invariants checked once; the
   constructed `Game` is always valid.
3. **Private constructor.** Forces use of the Builder.

**Why Builder here?** Game has many optional parts (board entities,
player names, dice config), and there are invariants to check at
the end. Without Builder you'd have a constructor with 5
parameters and validation scattered. **Builder centralizes
construction.**

## Chapter 7 — The game loop

```java
public void play() {
    if (players.size() < 2) {
        System.out.println("Need at least 2 players.");
        return;
    }
    status = GameStatus.RUNNING;
    while (status == GameStatus.RUNNING) {
        Player current = players.poll();
        takeTurn(current);
        if (status == GameStatus.RUNNING) {
            players.add(current);   // back to the queue
        }
    }
    System.out.println("Winner: " + winner.getName());
}

private void takeTurn(Player p) {
    int roll = dice.roll();
    int next = p.getPosition() + roll;

    if (next > board.getSize()) {
        System.out.println(p.getName() + " overshoots; turn forfeited.");
        return;
    }
    if (next == board.getSize()) {
        p.setPosition(next);
        winner = p;
        status = GameStatus.FINISHED;
        return;
    }

    int finalPos = board.getFinalPosition(next);   // applies snake/ladder
    p.setPosition(finalPos);

    if (roll == 6) {
        takeTurn(p);    // extra turn (recursion)
    }
}
```

**Three notes:**

1. **Queue-based turn rotation.** Pop, take turn, push back.
   Clean and order-preserving.
2. **`board.getFinalPosition(square)` absorbs snake/ladder.** If
   nothing's there, returns `square` itself.
3. **Recursive extra-turn-on-6.** Reads exactly like the rule.
   Could in principle stack overflow with many consecutive 6s;
   convert to iteration if concerned.

## Chapter 8 — The Board entity model

```java
public abstract class BoardEntity {
    protected final int start;
    protected final int end;
    public BoardEntity(int start, int end) {
        this.start = start;
        this.end = end;
    }
    public int getStart() { return start; }
    public int getEnd() { return end; }
}

public class Snake extends BoardEntity {
    public Snake(int head, int tail) {
        super(head, tail);
        if (tail >= head) throw new IllegalArgumentException("Snake tail must be below head");
    }
}

public class Ladder extends BoardEntity {
    public Ladder(int bottom, int top) {
        super(bottom, top);
        if (top <= bottom) throw new IllegalArgumentException("Ladder top must be above bottom");
    }
}

public class Board {
    private final int size;
    private final Map<Integer, BoardEntity> entitiesByStart = new HashMap<>();

    public Board(int size, List<BoardEntity> entities) {
        this.size = size;
        for (BoardEntity e : entities) entitiesByStart.put(e.getStart(), e);
    }

    public int getFinalPosition(int square) {
        BoardEntity e = entitiesByStart.get(square);
        return e == null ? square : e.getEnd();
    }
}
```

**Polymorphism over conditional.** The game loop never asks
"is this square a snake?"; it asks the board for the final
position. The Board doesn't ask either — it just returns the
entity's end.

Adding a new tile type ("teleport to random square") is a new
`BoardEntity` subclass. Zero changes elsewhere.

## Chapter 9 — Concurrency

The LLD is single-threaded by design. Player turns are serial; no
race conditions to worry about. **The scale-up version (Part III)
adds threading.**

## Chapter 10 — Tests

| Scenario | Assertion |
|---|---|
| Build with 1 player | Throws |
| Land on a snake | Position decreases |
| Land on a ladder | Position increases |
| Roll exactly to final | Wins |
| Overshoot | Position unchanged; next player's turn |
| Roll 6 then anything | Player gets two moves |
| 1000-roll game | Eventually terminates |

## Chapter 11 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Builder pattern | Clean construction + invariants | Slightly more code |
| Polymorphic BoardEntity | Open to new tile types | More classes |
| Recursive extra-turn | Reads like the rule | Theoretical stack depth |
| Queue-based rotation | Order-preserving | Slight indirection |

# Part III — Scaling to Multiplayer

## Chapter 12 — From single-process to online

The LLD runs in one process. An online multiplayer Snake & Ladder
platform scales it across a cluster.

```text
   players (4) ── WebSocket ──▶ ┌──────────────────┐
                                  │ Realtime gateway │
                                  └────┬─────────────┘
                                       │
                                       ▼
                          ┌────────────────────────┐
                          │ Game-state service     │ actor per game;
                          │ (consistent-hashed     │ in-memory state
                          │  by roomId)            │
                          └────────────────────────┘
                                       │ persists per turn
                                       ▼
                                ┌────────────┐
                                │ Redis      │ room state, TTL
                                └────────────┘

   ┌──────────────────┐   matchmake   ┌────────────────────┐
   │ Matchmaking queue│ ────────────▶ │ Game creator       │
   │ (Redis ZSET)     │               └────────────────────┘
   └──────────────────┘
```

### 12.1 The Actor-per-Game model

Each active game is a **single-threaded actor** on a node in the
cluster. Messages (player moves, timeouts) enter the actor's
mailbox; the actor processes them serially.

**No concurrency bugs at the game level** — one writer per game.

### 12.2 Server-authoritative dice

The classic online-game trap: trusting client dice rolls. We
**roll on the server**:

```text
1. Game start: server commits to a per-game secret s.
   Publishes hash(s) to clients.
2. Each turn: server rolls dice(s, turn_number) = SHA(s || n) mod 6 + 1.
3. Game end: server reveals s.
4. Clients verify the hash and recompute every roll.
```

**Commit-reveal** proves the dice were honest after the fact.

### 12.3 Disconnect / reconnect

Players close their laptop. The game pauses; their turn rotates to
the next player after a 30-second timeout (or a bot takes over).
Reconnect rejoins the same game (via Redis room state lookup).

### 12.4 Matchmaking

Players join a queue (Redis ZSET keyed by skill / time-control).
The matcher pairs N players; creates a room; redirects them to
the game-state service.

## Chapter 13 — Wrap-up

What survives unchanged: **the LLD's class model**. `Game`,
`Board`, `BoardEntity`, `Player`, `Dice` — all run inside the
actor. The actor itself is the orchestration layer; the rules
are the LLD.

That's the lesson: **a clean LLD is the kernel; scale is the
shell around it**.

## Chapter 14 — Revision card

<div class="revision" markdown="1">

**Revision card — Snake & Ladder**

**LLD**
- **Builder pattern** for game construction; invariants in
  `build()`.
- **Polymorphic `BoardEntity`** (Snake, Ladder); board doesn't
  switch on type.
- Queue-based turn rotation; recursive extra-turn-on-6.
- `Board.getFinalPosition(square)` absorbs snake/ladder.

**Scale-up**
- **Actor per game** on consistent-hashed cluster.
- **Server-authoritative dice** with commit-reveal proof.
- **Redis** for room state + matchmaking queue.
- Reconnect via room state lookup.

**Hard parts (none in LLD; for scale)**: actor concurrency,
provable fairness.

</div>

## Chapter 15 — Elevator pitch

> *"Snake & Ladder modeled with the Builder pattern, a
> polymorphic `BoardEntity` for snake/ladder transitions, and
> a queue-based game loop. At scale, each game runs as a
> single-threaded actor on a consistent-hashed cluster; dice
> are server-authoritative with commit-reveal proof; Redis
> holds room state for reconnect."*
