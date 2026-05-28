# Deck of Cards & BlackJack

The warmup most candidates have seen, but few model well. The trap is to
build a deck and stop there — the interesting design lives one layer up,
in the *game* (BlackJack) that uses the deck. Two patterns earn their keep:
**Iterator** for the deck, **Strategy** for the game's win condition.

## Requirements

- A standard **52-card deck**: 4 suits × 13 ranks.
- **Shuffle**, **deal one card**, check how many remain.
- A **BlackJack** game on top of the deck:
  - Dealer + N players.
  - Each gets two cards; players hit or stand; dealer hits to 17.
  - Standard scoring (face cards = 10; ace = 1 or 11; bust at > 21).

## The hard part

There isn't a single algorithm. The interview wins are:

1. A **clean separation** between the deck (a reusable primitive) and the
   game (which uses it).
2. **Card values that don't lie** — an Ace's "1 or 11" is the canonical
   trap. Don't push that decision into every scoring loop; encapsulate it.

## Design

| Class | Role |
|---|---|
| `Suit` (enum) | HEARTS, DIAMONDS, CLUBS, SPADES. |
| `Rank` (enum) | TWO ... ACE; carries blackjack value + name. |
| `Card` | Suit + Rank; immutable value object. |
| `Deck` (implements `Iterable<Card>`) | Shuffle, deal, remaining. |
| `Hand` | A player's hand; computes blackjack score. |
| `Player` (abstract) + `Dealer`, `User` | Different decision rules. |
| `WinStrategy` | How to determine the winner given final hands. Strategy. |
| `BlackjackGame` | Orchestrator. |

<pre class="diagram">
   Deck (implements Iterable<Card>):
      for (Card c : deck) { ... }       // shuffles and yields one card per next()

   BlackjackGame:
     while a player wants a card:
        player.decide(hand)  →  HIT  or  STAND
        if HIT:  hand.add(deck.deal())
        if hand.isBust():  player out
     dealer plays (hit while score < 17)
     winStrategy.decide(players, dealer)
</pre>

## Pattern: Iterator for the deck

A deck is naturally **iterable** — but with a twist: each iteration step is
a destructive deal (the card is removed). Java's `Iterator` fits perfectly:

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
            public Card next()       { return deal(); }
        };
    }
}
```

That tiny `Iterator` lets the deck flow naturally into for-each loops in
test code while still being safe (the destructive semantics are correct
for a deck).

For multi-deck "shoes" (BlackJack tables use 6 or 8 decks shuffled
together), the same `Deck` class can hold 6 × 52 cards. The game doesn't
change.

## Encapsulating the Ace

The classic mistake: storing rank values as ints and scattering "if ace,
adjust" logic across every scoring site. Better — let `Hand` own the rule:

```java
public class Hand {
    private final List<Card> cards = new ArrayList<>();

    public void add(Card c) { cards.add(c); }

    /** Best legal score: count aces as 11 unless that busts; then as 1. */
    public int score() {
        int total = 0, aces = 0;
        for (Card c : cards) {
            total += c.rank().blackjackValue();
            if (c.rank() == Rank.ACE) aces++;
        }
        while (total > 21 && aces > 0) { total -= 10; aces--; }
        return total;
    }

    public boolean isBust()      { return score() > 21; }
    public boolean isBlackjack() { return cards.size() == 2 && score() == 21; }
}
```

That `while (total > 21 && aces > 0) { total -= 10; ... }` is the entire
Ace rule, in one place. Everywhere else can just call `hand.score()`.

## Pattern: Strategy for the win condition

BlackJack's win rules are *not* trivial: blackjack beats 21-on-three-cards,
ties push, dealer bust pays everyone still in. Encoding that in a
`WinStrategy` keeps the game loop clean and lets variants drop in (Spanish
21, double-deck-down rules):

```java
interface WinStrategy {
    Map<Player, Outcome> decide(List<Player> players, Player dealer);
}
```

## Player decisions

A `Player` has its own decision rule — that's where **polymorphism**
earns its keep, just like the pieces in Chess:

```java
abstract class Player {
    final Hand hand = new Hand();
    abstract Decision decide();
}

class Dealer extends Player {
    Decision decide() { return hand.score() < 17 ? HIT : STAND; }
}

class HumanPlayer extends Player {
    Decision decide() { /* read from input / UI */ }
}
```

The game loop doesn't switch on player type — same as chess pieces.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Deck implements `Iterable` | Idiomatic Java; clean for tests | "Destructive iteration" is unusual; document it |
| `Hand.score()` owns Ace logic | One place to fix bugs | Slightly more in `Hand` |
| `WinStrategy` interface | Variants drop in | One more interface |
| Polymorphic `Player.decide` | Clean for AI / human / dealer | One class per player type |

<div class="revision" markdown="1">

**Revision card — Deck of Cards & BlackJack**

- **Deck implements `Iterable<Card>`**; `next()` deals destructively.
- **Hand.score()** owns the Ace's "1 or 11" rule — one place, easy to test.
- **Player.decide()** as polymorphism (Dealer vs Human vs AI) keeps the
  game loop straight.
- **Strategy for the win condition** — BlackJack's rules and variants
  drop in cleanly.
- Multi-deck "shoes" (6×52) reuse the same `Deck` class.

</div>
