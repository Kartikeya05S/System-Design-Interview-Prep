<div class="title-page">
<div class="title">Deck of Cards &amp; BlackJack</div>
<div class="subtitle">A Complete System Design — LLD + Scaling to a Card-Room Platform</div>
<div class="edition">Per-Design Edition · System Design Interview Prep</div>
</div>

# Preface

The warmup most candidates have seen, but few model well. The
trap is to build a deck and stop there — the interesting design
lives one layer up, in the *game* (BlackJack) using the deck.
Two patterns: **Iterator** for the deck, **Strategy** for the
game's win condition.

# Part I — The Problem

## Chapter 1 — What we're building

```text
A standard 52-card deck:
   4 suits × 13 ranks
   shuffle, deal, count remaining

BlackJack on top of the deck:
   dealer + N players
   each gets two cards; players hit or stand
   dealer hits to 17
   scoring: face cards = 10; ace = 1 or 11; bust at > 21
```

The interview wins: **clean separation** between deck (reusable
primitive) and game; **the Ace doesn't lie** (encapsulate the
"1 or 11" rule).

## Chapter 2 — Requirements

### Functional
- Standard 52-card deck; shuffle; deal; remaining count.
- BlackJack: dealer + N players; hit/stand; bust; dealer-hits-to-17.

### Non-functional
- **Deck is reusable** (poker, gin rummy, etc.).
- **Card values don't lie** (Ace is 1 or 11).

### Out of scope
- AI players.
- Network multiplayer (covered in scale-up).

## Chapter 3 — One sentence

> *"Deck implements `Iterable<Card>` (destructive iteration =
> dealing); Hand owns the Ace's '1 or 11' rule; player decisions
> are polymorphic (Dealer / Human); WinStrategy abstracts the
> game's rule set."*

# Part II — Low-Level Design

## Chapter 4 — The class diagram

```text
   Suit:  HEARTS / DIAMONDS / CLUBS / SPADES
   Rank:  TWO ... ACE; carries blackjackValue + name

   ┌──────┐         ┌──────────────────┐
   │ Card │ value   │ Deck             │ Iterable<Card>
   │ suit │         │  cards: List     │  shuffle()
   │ rank │         │  ────             │  deal()
   └──────┘         │  iterator():      │  remaining()
                    │   destructive    │
                    └──────────────────┘

   ┌──────────────────┐
   │ Hand             │
   │  cards: List     │  add(card)
   │  ───              │  score() — owns Ace logic
   │  isBust()         │  isBlackjack()
   └──────────────────┘

   ┌──────────────────┐
   │ Player (abstract)│
   │  hand             │
   │  decide() — Hit/Stand
   └────────┬─────────┘
            ├── Dealer (hits to 17)
            └── HumanPlayer (network/console input)

   ┌──────────────────┐
   │ WinStrategy      │ Strategy
   │  decide(players, │
   │   dealer)         │
   └──────────────────┘

   ┌──────────────────┐
   │ BlackjackGame    │ orchestrator
   └──────────────────┘
```

## Chapter 5 — Deck = Iterable<Card>

```java
public class Deck implements Iterable<Card> {
    private final List<Card> cards = new ArrayList<>();

    public Deck() {
        for (Suit s : Suit.values())
            for (Rank r : Rank.values())
                cards.add(new Card(s, r));
    }

    public void shuffle() { Collections.shuffle(cards); }
    public int remaining() { return cards.size(); }

    public Card deal() {
        if (cards.isEmpty()) throw new IllegalStateException("Deck empty");
        return cards.remove(cards.size() - 1);
    }

    @Override
    public Iterator<Card> iterator() {
        return new Iterator<>() {
            public boolean hasNext() { return remaining() > 0; }
            public Card next() { return deal(); }
        };
    }
}
```

**Destructive iteration semantics** — each `next()` deals a card.
Works perfectly in for-each loops; clean and idiomatic.

For multi-deck "shoes" (BlackJack uses 6-8 decks shuffled), the
same `Deck` class can hold `6 × 52` cards. **Game code doesn't
change.**

## Chapter 6 — Encapsulating the Ace

The classic mistake: storing rank as `int` and scattering
"if ace, adjust" everywhere. Better — let `Hand` own the rule:

```java
public class Hand {
    private final List<Card> cards = new ArrayList<>();

    public void add(Card c) { cards.add(c); }

    /** Best score: count aces as 11 unless that busts; then as 1. */
    public int score() {
        int total = 0, aces = 0;
        for (Card c : cards) {
            total += c.rank().blackjackValue();
            if (c.rank() == Rank.ACE) aces++;
        }
        while (total > 21 && aces > 0) {
            total -= 10;     // convert an Ace from 11 to 1
            aces--;
        }
        return total;
    }

    public boolean isBust() { return score() > 21; }
    public boolean isBlackjack() {
        return cards.size() == 2 && score() == 21;
    }
}
```

**The Ace rule, in one place.** Everywhere else can just call
`hand.score()` — no special-casing leaks anywhere.

## Chapter 7 — Player polymorphism

```java
abstract class Player {
    final Hand hand = new Hand();
    abstract Decision decide();
    public Hand getHand() { return hand; }
}

class Dealer extends Player {
    Decision decide() { return hand.score() < 17 ? HIT : STAND; }
}

class HumanPlayer extends Player {
    Decision decide() {
        // read from input / network
        System.out.print(hand + " — hit or stand? ");
        return readInput();
    }
}
```

**Game loop doesn't switch on player type** — same as Chess
pieces. Adding an AI player (`AIPlayer extends Player`) is one
new class.

## Chapter 8 — Strategy for win condition

BlackJack's rules: blackjack beats 21-on-three-cards; ties push;
dealer bust pays everyone still in.

```java
interface WinStrategy {
    Map<Player, Outcome> decide(List<Player> players, Player dealer);
}

class StandardBlackjackWin implements WinStrategy {
    public Map<Player, Outcome> decide(List<Player> players, Player dealer) {
        Map<Player, Outcome> out = new HashMap<>();
        int dscore = dealer.getHand().score();
        boolean dbust = dealer.getHand().isBust();
        for (Player p : players) {
            int ps = p.getHand().score();
            if (p.getHand().isBust()) out.put(p, Outcome.LOSE);
            else if (dbust)          out.put(p, Outcome.WIN);
            else if (ps > dscore)    out.put(p, Outcome.WIN);
            else if (ps < dscore)    out.put(p, Outcome.LOSE);
            else                      out.put(p, Outcome.PUSH);
        }
        return out;
    }
}
```

Variants (Spanish 21, double-deck-down) drop in as new strategies.

## Chapter 9 — The game loop

```java
public class BlackjackGame {
    private final Deck deck = new Deck();
    private final List<Player> players;
    private final Player dealer = new Dealer();
    private final WinStrategy winStrategy;

    public void playRound() {
        deck.shuffle();

        // Deal two cards to each player and the dealer.
        for (int i = 0; i < 2; i++) {
            for (Player p : players) p.getHand().add(deck.deal());
            dealer.getHand().add(deck.deal());
        }

        // Each player hits until STAND or BUST.
        for (Player p : players) {
            while (!p.getHand().isBust() && p.decide() == HIT) {
                p.getHand().add(deck.deal());
            }
        }

        // Dealer hits to 17.
        while (dealer.decide() == HIT) {
            dealer.getHand().add(deck.deal());
        }

        Map<Player, Outcome> results = winStrategy.decide(players, dealer);
        // ... settle bets, print outcomes
    }
}
```

Clean. Each player decides; dealer plays its mechanical rule; win
strategy evaluates.

## Chapter 10 — Tests

| Scenario | Assertion |
|---|---|
| Two-card 21 | Blackjack |
| Ace + 9 + 5 | Score = 15 (Ace as 1) |
| Ace + 5 + 5 | Score = 21 (Ace as 11) |
| Bust at 22 | Lose |
| Dealer bust, player standing | Player wins |
| Equal scores | Push |
| Multi-deck shoe | Same code with `new Deck(6)` |

## Chapter 11 — Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Deck implements `Iterable` | Idiomatic; clean tests | "Destructive iteration" is unusual; document it |
| `Hand.score()` owns Ace logic | One place to fix bugs | Slightly more in `Hand` |
| Player.decide() polymorphism | AI/Human/Dealer drop in | One class per type |
| Strategy for win | Variants drop in | One interface |

# Part III — Scaling to an Online Card-Room

## Chapter 12 — From one table to many

A private one-table game becomes Zynga Poker / PokerStars /
Adda52. **Multi-table, server-authoritative, audited.**

### 12.1 Architecture

```text
   player ── WebSocket ──▶ ┌──────────────────┐
                            │ Table gateway    │
                            └────┬─────────────┘
                                 │
                                 ▼
                      ┌──────────────────────┐
                      │ Table service        │  actor per table
                      │ (owns deck + state)  │  consistent-hashed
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
```

### 12.2 Provably fair shuffles (commit-reveal)

A naïve server "I shuffled, trust me" is not acceptable in a
real-money game. **Commit-reveal:**

```text
1. Before the hand, server generates random seed S.
2. Server publishes a commitment: hash(S || hand_id).
3. Server shuffles the deck using PRNG(S).
4. Hand plays.
5. After the hand ends, server reveals S.
6. Any player can verify hash(S || hand_id) and recompute the
   shuffle.
```

The server commits **before** knowing the outcome; reveals
**after**. Can't bias the shuffle.

For extra strength, combine server seed with each player's
contributed nonce (provably-fair coin-flip protocol).

### 12.3 Anti-collusion

Two friends at the same poker table can soft-play. The audit
stream feeds:
- **Same-IP / device fingerprint** at same table → instant flag.
- **Statistical pattern detection** — win-rate skews; account
  pairs that join same tables far more than random.
- **Hand-history analysis** — folding to bets that a model says
  have positive EV.

High-confidence → auto-flag; medium → human review queue.

### 12.4 Real-money compliance

Regulated card rooms have requirements that shape the
architecture:
- **Every game event logged immutably and signed** (Kafka + S3
  with hash-chaining).
- **KYC / AML** at signup; monitoring on deposits/withdrawals.
- **RTP (return-to-player)** certified by external auditors;
  commit-reveal makes this auditable.
- **Self-exclusion** with hard server-side enforcement.

This compliance burden is **the actual reason** real-money card
platforms are 10× the complexity of "just a card game."

### 12.5 What survives from the LLD

- **Deck**, **Card**, **Hand**, **WinStrategy** — unchanged inside
  the table actor.
- **PRNG with per-hand seed** is what makes the shuffle
  reproducible for audit.
- **Player.decide()** polymorphism unchanged; HumanPlayer becomes
  a network input.

## Chapter 13 — Wrap-up

**What survives**: the entire LLD class hierarchy lives inside
the table actor. The compliance / audit / anti-collusion layers
wrap around it.

## Chapter 14 — Revision card

<div class="revision" markdown="1">

**Revision card — Deck of Cards & BlackJack**

**LLD**
- **Deck implements `Iterable<Card>`**; `next()` deals
  destructively.
- **Hand.score()** owns the Ace's "1 or 11" rule — one place.
- **Player.decide()** as polymorphism (Dealer vs Human vs AI).
- **Strategy for win condition** — variants drop in cleanly.
- Multi-deck shoes (6×52) reuse same `Deck` class.

**Scale-up (online card-room)**
- **Actor per table** on consistent-hashed cluster.
- **Commit-reveal shuffle** with `hash(seed || hand_id)`; reveal
  seed after hand for verification.
- **Immutable, signed audit log** in Kafka + S3.
- **Anti-collusion** detector as Kafka consumer.
- **Real-money compliance** (KYC, AML, self-exclusion, RTP) is
  often the dominant complexity.

**Hard part**: encapsulate the Ace's "1 or 11" so it doesn't
leak everywhere.

</div>

## Chapter 15 — Elevator pitch

> *"Deck is `Iterable<Card>` with destructive iteration;
> Hand.score() owns the Ace's '1 or 11' rule in one place;
> Player.decide() is polymorphic (Dealer hits to 17; Human
> reads input); WinStrategy abstracts the rule set. Multi-
> deck shoes reuse the same class. At card-room scale, actor
> per table on consistent-hashed cluster; provably-fair
> commit-reveal shuffles; immutable signed audit logs on
> Kafka+S3; anti-collusion as a Kafka consumer; the LLD's
> class hierarchy survives unchanged."*
