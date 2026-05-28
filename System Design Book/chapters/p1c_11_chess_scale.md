# Scaling Chess to an Online Chess Platform

Chess.com / Lichess: tens of millions of users, hundreds of thousands of
concurrent games, ELO ratings, anti-cheat, broadcast tournaments. The LLD's
piece-and-board model is unchanged; the platform around it is the
interesting design.

## What changes

- **Matchmaking** by skill and time control.
- **Concurrent games** with strict timing (clocks).
- **ELO rating updates** after each game.
- **Anti-cheat** detection against engine-assisted play.
- **Broadcast** of tournaments (spectator scale).

## Back-of-envelope

| Quantity | Estimate |
|---|---|
| Active users / day | 5M |
| Concurrent active games | 200K |
| Moves / sec (cluster-wide) | 200K × ~1 move/3s = ~70K |
| Spectators on top game | 100K (Magnus livestream) |
| Game records / day | 5M |

## High-level design

<pre class="diagram">
                                    ┌──────────────────┐
   client ── WebSocket ───────────▶ │ Game gateway     │
                                    └──────┬───────────┘
                                            │
                                            ▼
                              ┌─────────────────────────┐
                              │ Game-state service      │ (actor per game,
                              │  (per-game actor)       │  consistent-hashed)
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
</pre>

## The interesting problems

### Game actor per game

Same shape as Snake & Ladder at scale: each game is a **single-threaded
actor** holding the board state. Moves enter a per-game mailbox; the actor
validates with the LLD's `ChessGame.move`, persists, broadcasts. No
concurrency bugs inside a game; horizontal scale across games via
consistent hashing.

### Time controls

Each player has a clock. The actor tracks `remainingTime[player]`; on a
move, deducts (move-arrival-time − last-move-time). If a player's time hits
zero, the actor declares them lost. The clock is **server-authoritative** —
clients can suggest times, but the actor decides.

This requires careful **NTP-synced server clocks** and "ping-time
compensation": the server may credit the player back a portion of network
RTT to be fair. Lichess and Chess.com both publish their algorithms.

### Anti-cheat

The most interesting problem on these platforms. Two layers:

- **Heuristic real-time flags.** Moves that match the top engine choice with
  suspiciously high frequency, or whose timing is too uniform, raise a
  flag. Action: queue for review or insert subtle "puzzles" the cheater
  shouldn't be able to solve.
- **Post-game ML pipeline.** A model trained on labelled cheater games
  scores each finished game; high-confidence cheaters get banned.

The Kafka stream of moves feeds both layers. The game itself never blocks
on the cheat check.

### ELO updates

After each game, an ELO updater consumes the result event:

```text
new_rating(white) = old_rating + K * (result - expected)
expected = 1 / (1 + 10^((opp_rating - my_rating) / 400))
```

Reads from the ratings KV; CAS-updates. Two simultaneous game endings can't
collide because one user can only finish one game at a time per actor.

### Spectator fan-out

The Magnus game with 100K spectators is the same fan-out problem as
ride-sharing updates: a separate **broadcast tier** maintains the spectator
WebSockets, subscribes to the game's event stream, and pushes moves out.
The game actor publishes once; the broadcast tier scales independently.

## What the LLD taught that still matters

- **Each piece's `canMove`** is unchanged. It validates moves inside the
  actor.
- **Layered validation** in `ChessGame.move` runs on every server-side
  move, regardless of client lies.
- **Polymorphism over conditionals** is what makes adding chess variants
  (King-of-the-Hill, Atomic) cheap.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Actor per game | One writer per game; no concurrency bugs | Per-game memory footprint |
| Server-authoritative time | Fair, exploit-resistant | Network compensation math |
| Real-time + ML anti-cheat | Catches engine cheating | False positives need human review |
| Separate broadcast tier | Spectators don't slow players | One more service |

<div class="revision" markdown="1">

**Revision card — Online chess platform**

- **Actor per game** on a consistent-hashed cluster.
- **Server-authoritative clocks** with RTT compensation.
- **Anti-cheat = real-time flags + post-game ML** consuming the move stream.
- **ELO updater** is a Kafka consumer; uses CAS on the ratings KV.
- **Spectator fan-out** lives on a separate tier that scales independently.
- The LLD's **piece polymorphism + layered validation** is unchanged.

</div>
