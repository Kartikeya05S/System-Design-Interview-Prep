# Scaling Snake & Ladder to a Real-Time Multiplayer Platform

The chapter version is a single-process game loop. Make it a real online
platform with millions of concurrent rooms and the design moves into Part II
territory — matchmaking, room state, real-time fan-out.

## What changes

- **Many concurrent rooms**, each with 2–4 players, each in its own state.
- **Real-time turn updates** to all players in a room (sub-200ms).
- **Disconnections / reconnects** mid-game; **idle-timeout** to bots or forfeit.
- **Matchmaking** for casual queues.
- **Anti-cheat** for the dice (clients can't generate their own rolls).

## Back-of-envelope

| Quantity | Estimate |
|---|---|
| Concurrent rooms (peak) | 200K |
| Avg messages per turn (broadcast to room) | 4 |
| Turn rate per room | 1 turn / 5s |
| Total message QPS | 200K × 4 / 5 = **160K /sec** |
| Room state size | 200 B |
| Total state in memory | 40 MB — trivial |

## High-level design

<pre class="diagram">
                              ┌─────────────────┐
   client ──── WebSocket ───▶ │ Realtime gateway│
                              └────┬────────────┘
                                   │
                                   ▼
                         ┌────────────────────┐
                         │ Game-state service │ (one shard per room
                         │  (per-room actor)  │  via consistent hashing)
                         └────────┬───────────┘
                                  │ persists
                                  ▼
                         ┌────────────────────┐
                         │ Redis (room state, │
                         │ TTL while playing) │
                         └────────────────────┘

   ┌────────────────┐  match  ┌────────────────────┐
   │ Matchmaking    │ ──────▶ │ Room creator       │
   │  queue (Redis) │         └────────────────────┘
   └────────────────┘
</pre>

## The one interesting twist: server-authoritative dice

The classic "online game" trap: trusting the client to roll the dice. The
server must roll, and the roll must be **verifiable** by the client later (so
they trust no funny business):

1. At room start, the server commits to a per-room secret `s`.
2. Each turn, the server sends `roll = SHA(s || turn_number) mod 6 + 1`.
3. At game end, the server reveals `s`. Clients verify the chain.

This is the **commit-reveal** pattern from cryptography, sized down to a board
game. Almost free; eliminates client tampering.

## Concurrency model: actor per room

Each room is a **single-threaded actor**. Messages (player moves, timeouts)
enter a per-room mailbox; the room processes them serially. This dodges all
concurrency bugs at the room level: there's only one writer per room.

A real implementation: each room hashes to a node in a service cluster
(consistent hashing on `roomId`); the node owns the room's actor. Reconnect
routes the same client back to the same node.

## Failure modes

| Failure | Mitigation |
|---|---|
| Player disconnects | Pause turn timer for 30s; then bot-play; rejoin restores their seat |
| Node crash | Room state persisted to Redis every turn; new node loads on takeover |
| Massive load on one room (spectated tournament?) | Spawn a read-only fan-out layer; broadcast not per-player |
| Bot abuse / scripted clients | Server-authoritative rolls + per-account rate limits |

## What this teaches that the LLD didn't

The LLD's `Game.takeTurn` becomes the actor's message handler. The board /
piece / dice classes stay exactly the same. **The OOP model survives;
distribution wraps around it.** That's the lesson worth taking into every
"now scale it" follow-up: a clean LLD is the kernel; HLD is the shell.

<div class="revision" markdown="1">

**Revision card — Snake & Ladder at scale**

- **Actor per room** on a consistent-hashed cluster; one writer per room
  kills concurrency bugs.
- **Server-authoritative dice** with commit-reveal proves no cheating.
- **WebSocket gateway** for real-time push; Redis for room state with TTL.
- The LLD's game loop is *unchanged*; distribution is a layer around it.

</div>
