# Scaling Tic-Tac-Toe to an Online Multiplayer Game Platform

The LLD is a tiny in-memory loop. A real online TTT (or any small turn-
based game — Connect Four, Reversi, mini-chess) is **matchmaking +
actor-per-game + ELO**, the same shape as the Snake & Ladder scale-up
plus skill-based pairing.

## What changes

- **Matchmaking** between strangers, by skill (ELO) and time control.
- **Concurrent rooms** at scale — hundreds of thousands.
- **ELO rating** updates after each game.
- **Resilience** — disconnects, reconnects, opponent abandonment.
- **Mild anti-cheat** — a TTT engine is trivial; the server enforces moves.

## Back-of-envelope

| Quantity | Estimate |
|---|---|
| Concurrent games (peak) | 200K |
| Games / day | 5M |
| Moves per game (avg) | 6 |
| Move QPS | ~50K /sec peak |
| Matchmaking requests / sec | ~5K |
| Game state size | < 1 KB — trivial |

## High-level design

<pre class="diagram">
   client ── WebSocket ──▶ ┌──────────────────┐
                            │ Realtime gateway │
                            └────┬─────────────┘
                                 │
                ┌────────────────┼─────────────────────┐
                ▼                ▼                     ▼
       ┌────────────────┐ ┌──────────────────┐ ┌─────────────────┐
       │ Matchmaking    │ │ Game-state       │ │ ELO updater     │
       │ queue (Redis   │ │ service          │ │ (Kafka consumer │
       │  ZSET by ELO)  │ │ (actor per game) │ │  of game-ended) │
       └────────────────┘ └─────────┬────────┘ └─────────────────┘
                                     │ persists per move
                                     ▼
                          ┌────────────────────┐
                          │ Redis (room state) │
                          └────────────────────┘
</pre>

## The interesting parts

### ELO-based matchmaking

Players in queue are stored in a Redis sorted set keyed by their rating.
A matcher process scans the ZSET, pairing players whose ELOs are within
a tolerance window — and **expanding the window over time** so nobody
waits forever:

```text
window(t_in_queue) = base_window + per_second * t_in_queue
```

After 30 seconds in queue, a 1500-rated player can match anyone in
1400–1600. After two minutes, anyone in the queue.

### Server-authoritative moves

Same lesson as the Snake & Ladder addendum: the **server validates every
move** with the LLD's `WinStrategy`. A client can lie about their move;
the server is the truth. With TTT this is trivial; with Connect Four /
Reversi / mini-chess the same idea expands without architectural change.

### ELO update is a pure event-stream consumer

```text
on game_ended event:
   winner_new = winner_old + K * (1 - expected(winner, loser))
   loser_new  = loser_old  + K * (0 - expected(loser, winner))
   update ratings KV with CAS on each player's row
```

K is a tuning constant (~30 for casual, lower for ranked). The CAS handles
the rare case where two of your games end at the same instant.

### Actor per game, same as Snake & Ladder

Each room is a single-threaded actor on a consistent-hashed node. Reads
of `WinStrategy.check` happen inside the actor; no concurrency bugs.
Reconnect routes to the same node (sticky by `roomId`).

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Expanding ELO window | Bounded wait time | Mismatched skills near top |
| Actor per game | One writer per game; clean | Memory per active game |
| ELO via event consumer | Replayable, decoupled | Slight lag on rating shown |
| Server-authoritative moves | No cheating possible | All moves through the server |

<div class="revision" markdown="1">

**Revision card — TTT at scale**

- **Matchmaking** = Redis ZSET keyed by ELO + an expanding-window matcher.
- **Actor per game** (consistent-hashed) — same pattern as Snake & Ladder
  and Chess.
- **ELO update** is a Kafka consumer of `game_ended`; CAS on the ratings KV.
- **Server-authoritative moves** kill the only realistic cheat surface.
- The LLD's `WinStrategy` is unchanged inside the actor.

</div>
