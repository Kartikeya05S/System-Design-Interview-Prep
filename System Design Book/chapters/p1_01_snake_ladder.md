# Snake & Ladder

The shortest LLD in the book. It's a warm-up: a board with snakes/ladders, a
dice, a queue of players, a turn loop. Nothing tricky — but it's a clean
chance to show off the **Builder pattern** for game setup and a tight
implementation of a game loop.

## Requirements

- A square board sized `N×N` (numbered 1 to N²).
- Some squares have **snakes** (slide back down) or **ladders** (climb up).
- 2+ players take turns rolling a **6-sided die**; advance by the roll.
- A roll of **6** grants another turn.
- Land on a snake's head → slide to its tail; on a ladder's bottom → climb to
  its top.
- The player to land **exactly on the last square** wins. Overshooting forfeits
  the turn.

## The hard part

Honestly: there isn't one. It's a model + a loop. Where candidates lose
points is **messy construction** (a constructor with seven parameters and
optional snake/ladder lists) and **hidden coupling** between the game loop
and rendering.

## Design

| Class | Role |
|---|---|
| `Game` (with inner `Builder`) | The orchestrator and game loop. |
| `Board` | A square grid with snakes/ladders mapped onto it. |
| `BoardEntity` (abstract; `Snake`, `Ladder`) | Tail/head transitions on the board. |
| `Dice` | A roll method, parameterized by faces. |
| `Player` | Name + current position. |
| `GameStatus` enum | NOT_STARTED / RUNNING / FINISHED. |

<pre class="diagram">
   Game.Builder
      .setBoard(size, entities)
      .setPlayers(names)
      .setDice(dice)
      .build();

   game.play()  ─▶  while RUNNING:
                      player = queue.poll()
                      takeTurn(player)
                      if RUNNING: queue.add(player)
</pre>

## Pattern: Builder

`Game` has many parts (board size, snakes/ladders, players, dice). A
constructor with all of them is unreadable. A Builder:

```java
Game game = new Game.Builder()
        .setBoard(100, snakesAndLadders)
        .setPlayers(List.of("Alice", "Bob"))
        .setDice(new Dice(6))
        .build();
```

The `build()` method validates: board, players, and dice all set; ≥ 2 players;
no snake/ladder overlap; no head equals a tail elsewhere. Invariants in one
place; the rest of the code can trust them.

## The game loop

```java
public void play() {
    if (players.size() < 2) { /* error */ return; }
    status = GameStatus.RUNNING;
    while (status == GameStatus.RUNNING) {
        Player current = players.poll();
        takeTurn(current);
        if (status == GameStatus.RUNNING) {
            players.add(current);
        }
    }
}

private void takeTurn(Player p) {
    int roll = dice.roll();
    int next = p.getPosition() + roll;
    if (next > board.getSize()) return;          // overshoot — skip turn
    if (next == board.getSize()) {
        p.setPosition(next);
        status = GameStatus.FINISHED;
        winner = p;
        return;
    }
    int finalPos = board.getFinalPosition(next); // applies snake/ladder
    p.setPosition(finalPos);
    if (roll == 6) takeTurn(p);                  // extra turn
}
```

Two small details worth saying out loud:

- **Snakes and ladders are just a map** `square → destination`. `Board.getFinalPosition`
  returns `square` itself when nothing's there.
- The **extra-turn-on-six recursion** has a theoretical stack-overflow risk
  (many sixes in a row). For an interview it's fine; convert to a loop in
  production.

## What the simple model leaves out

Real board games have more: variable dice, multi-die rolls, "back to start"
squares, captures (land where someone is → they go back). All of these slot
into the same model — add new `BoardEntity` subtypes for variants and the
loop doesn't change. **Mention extensions; don't build them all.**

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Builder | Clean construction with invariants | Some boilerplate |
| `BoardEntity` polymorphism | Open to new tile types | Slightly more classes than a `Map<int,int>` |
| Recursive extra-turn | Reads exactly like the rule | Stack-depth worry under adversarial input |

<div class="revision" markdown="1">

**Revision card — Snake & Ladder**

- **Builder pattern** for the multi-part game setup with invariants in
  `build()`.
- `Board.getFinalPosition(square)` resolves snake/ladder.
- The game loop is **declarative** — a queue of players, a status, and a
  turn method.
- Extensions (variants, captures) are new `BoardEntity` types; the loop
  doesn't care.

</div>
