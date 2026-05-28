# Scaling Deck of Cards to an Online Card-Room Platform

The LLD is a private one-table card game. An online card room — Zynga
Poker, PokerStars, Adda52 — is **multi-table, server-authoritative,
audited**, with the deck as a small piece of a much larger trust
problem. The interesting concerns at scale are **fairness** (the deck
must be provably random), **anti-cheat** (collusion between players),
and — for real-money games — **regulation**.

## What changes

- Many concurrent **tables**, each its own game (Hold'em, Blackjack,
  Rummy).
- **Server holds the deck** (clients see only their hand).
- **Provably fair shuffle** — players must be able to verify the deck
  was shuffled honestly, after the fact.
- **Anti-collusion** — detect rings of players sharing card info.
- **Auditability** — every shuffle and deal logged for regulators.

## Back-of-envelope

| Quantity | Estimate |
|---|---|
| Concurrent tables (peak) | 200K |
| Players per table | 2–10 |
| Hands / table / hour | ~60 |
| Total hand events / sec | ~200K |
| Deck shuffles / sec | ~3K |
| Per-hand audit record | ~5 KB |
| Storage / month | ~40 TB (very compressible) |

## High-level design

<pre class="diagram">
   player ── WebSocket ──▶ ┌──────────────────┐
                            │ Table gateway    │
                            └────┬─────────────┘
                                 │
                                 ▼
                      ┌──────────────────────┐
                      │ Table service        │  (actor per table,
                      │ (owns deck + state)  │   consistent-hashed)
                      └──────┬───────────────┘
                              │ event per shuffle/deal/action
                              ▼
                      ┌──────────────────────┐
                      │ Audit log (Kafka,    │
                      │ immutable, signed)   │
                      └──────┬───────────────┘
                              │
              ┌───────────────┼───────────────┐
              ▼                                ▼
       ┌──────────────┐                ┌──────────────┐
       │ Collusion    │                │ Compliance   │
       │ detector     │                │ archive (S3) │
       └──────────────┘                └──────────────┘
</pre>

## The three interesting problems

### 1. Provably fair shuffles (commit-reveal)

A naïve server "I shuffled, trust me" is not acceptable in a real-money
game. The standard pattern is **commit-reveal**:

```text
1. Before the hand, the server generates a random seed S.
2. Server publishes a commitment: hash(S || hand_id).
3. Server shuffles the deck using PRNG(S).
4. The hand plays.
5. After the hand ends, the server reveals S.
6. Any player can:
       - verify hash(S || hand_id) == the prior commitment
       - run the same PRNG and confirm the shuffle was honest
```

Same shape as the Snake & Ladder addendum's dice. The key property:
the server **commits** before knowing how the hand will play out, and
the **reveal** happens only after the deal — so the seed can't be
chosen to favor any particular outcome.

For extra-strength: combine the server's seed with each player's
contributed nonce (a "fair coin-flip" protocol). Now nobody — including
the operator — can pre-determine the deck.

### 2. Anti-collusion

Two friends at the same poker table can soft-play (deliberately fold to
each other) or, with side communication, share hole-card info. The
audit stream feeds a detector:

- **Same-IP / device-fingerprint** at the same table is an instant flag.
- **Statistical pattern detection** — accounts whose win rates against
  each other are wildly different than chance, account pairs that join
  the same tables far more often than random.
- **Hand-history analysis** — folding to bets that a model says have a
  positive expected value.

High-confidence cases are auto-flagged; medium-confidence go to a human
review queue. Low-confidence stays as a feature in the next round of
model training.

### 3. Real-money compliance

Regulated card rooms have requirements that shape the architecture:

- **Every game event must be logged immutably and signed.** The audit
  log uses append-only storage (Kafka + S3, often with cryptographic
  hashes chaining each entry to the previous — a small blockchain in
  practice).
- **KYC** (know-your-customer) at signup; **AML** (anti-money-laundering)
  monitoring on deposits/withdrawals.
- **RTP** (return-to-player) certified by external auditors; the
  commit-reveal logs make this auditable.
- **Self-exclusion** — players must be able to self-ban with hard server-
  side enforcement.

This stuff is the actual reason real-money card platforms are 10× the
complexity of "just a card game." The LLD models the game; the platform
models the law.

## What survives from the LLD

- The **Deck**, **Card**, **Hand**, and **WinStrategy** classes are
  unchanged inside the table actor.
- The **PRNG with a per-hand seed** is what makes the shuffle
  reproducible for audit.
- **Player.decide()** polymorphism is unchanged; the human player
  becomes a network input rather than a console one.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Commit-reveal shuffle | Provably fair, auditable | Reveal exposes the seed (per-hand throwaway) |
| Audit log per event | Regulator-friendly | Storage cost |
| Anti-collusion ML | Catches non-obvious cheats | False positives need humans |
| Actor per table | One writer per table; clean | Memory per active table |

<div class="revision" markdown="1">

**Revision card — Card room at scale**

- **Commit-reveal shuffle** with `commit = hash(seed || hand_id)`; reveal
  `seed` after the hand ends so players can verify the shuffle.
- **Actor per table** on a consistent-hashed cluster — owns the deck and
  the state.
- **Immutable, signed audit log** in Kafka + S3 (often hash-chained).
- **Anti-collusion detector** is a Kafka consumer of the audit stream.
- **Real-money compliance** (KYC/AML, self-exclusion, RTP audits) is
  often the dominant complexity — the LLD's Deck and Hand are tiny by
  comparison.

</div>
