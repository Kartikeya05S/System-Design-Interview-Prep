# Design Patterns Toolkit

A pattern is an answer to a recurring design problem. Naming the pattern is
how you compress a paragraph of explanation into a word your interviewer
already knows. This chapter is the reference card. Each entry is the same
shape:

> **When** you reach for it. **Structure** in one ASCII picture. **Repo
> example.** **Gotcha** that interviewers love.

We cover the ten patterns that earn their keep across the 23 designs in this
book. If you internalize these ten, you can talk through almost any LLD without
ever consulting a catalog again.

## Strategy

**When.** "Multiple algorithms behind one interface, chosen at runtime."

**Structure.**
<pre class="diagram">
   ┌──────────────┐  uses  ┌──────────────────┐
   │   Context    │ ─────▶ │  Strategy iface  │
   └──────────────┘        └────────┬─────────┘
                                    │
                ┌───────────────────┼───────────────────┐
                ▼                   ▼                   ▼
       ┌────────────┐      ┌────────────┐      ┌────────────┐
       │  ConcreteA │      │  ConcreteB │      │  ConcreteC │
       └────────────┘      └────────────┘      └────────────┘
</pre>

**Repo example.** Rate Limiter has `RateLimitingStrategy` with `FixedWindow`,
`SlidingWindow`, and `TokenBucket`. The service knows nothing about which one
is plugged in. Splitwise has `SplitStrategy` with `Equal`, `Exact`, `Percent`.

**Gotcha.** The most common mistake is making the strategy interface so wide
(many methods, many parameters) that swapping in a new one is painful. A
strategy should usually be one method.

## State

**When.** "The set of legal actions depends on what state we're in."

**Structure.**
<pre class="diagram">
   ┌────────────┐       ┌──────────────────┐
   │  Context   │──▶────│   State iface    │
   └─────┬──────┘       └────────┬─────────┘
         │                       │
         │                  ┌────┴──────┐
         │                  ▼           ▼
         │             ┌─────────┐ ┌─────────┐
         │   delegates │ StateA  │ │ StateB  │
         └────────────▶│  ops    │ │  ops    │
                       └─────────┘ └─────────┘
              each state can change context.state
</pre>

**Repo example.** ATM has `IdleState`, `HasCardState`, `AuthenticatedState`.
`atm.withdraw(amount)` is just `currentState.withdraw(amount)` — the state
decides whether that's legal and what to do next. Trip lifecycle in Ride
Sharing is the same shape (REQUESTED → ASSIGNED → IN_PROGRESS → COMPLETED).

**Gotcha.** Tempting to fake State with `if (status == X) { … } else if …`. It
works for two states; it rots quickly for four. Once a method has three branches
on a status field, you have the State pattern hiding in your code — refactor it
out.

## Observer

**When.** "Tell N listeners when something happens, without the subject knowing
who they are."

**Structure.**
<pre class="diagram">
   ┌──────────┐  notify(event)  ┌────────────┐
   │ Subject  │ ──────────────▶ │ Observer 1 │
   │          │ ──────────────▶ │ Observer 2 │
   │          │ ──────────────▶ │ Observer N │
   └──────────┘                 └────────────┘
   subject.subscribe(observer)  / .unsubscribe(observer)
</pre>

**Repo example.** Notification System (channels react to a send). StackOverflow
uses it for reputation: an `Answer` posts a vote event; `ReputationManager`
listens and adjusts user scores.

**Gotcha.** Synchronous observers can stall the subject. For anything heavy,
publish to a queue and let observers consume asynchronously — that's the
distributed-systems form of this pattern.

## Factory (Simple Factory / Factory Method)

**When.** "Given some input, give me back the right concrete type."

**Structure.**
<pre class="diagram">
   ┌─────────────────────┐
   │  NotificationFactory│
   │  ─────────────────  │     EMAIL  ─▶  EmailSender
   │   create(channel)   │ ──▶ SMS    ─▶  SmsSender
   │                     │     PUSH   ─▶  PushSender
   └─────────────────────┘
</pre>

**Repo example.** `NotificationSenderFactory.createSender(channel)` in the
Notification System.

**Gotcha.** If the factory's `switch` keeps growing, that's a sign you should
register types into a `Map<Key, Supplier<Product>>` — keeps the factory open
to extension without re-editing it.

## Builder

**When.** "An object has many parts; you want construction to be readable and
to validate before producing the object."

**Structure.**
```java
Game game = new Game.Builder()
        .setBoard(100, snakesAndLadders)
        .setPlayers(names)
        .setDice(new Dice(6))
        .build();
```

**Repo example.** Snake & Ladder uses a `Game.Builder`.

**Gotcha.** Don't reach for Builder for objects with two parameters. Its value
shows up when you have ≥4, or when you have optional fields with sensible
defaults, or when there are invariants to check at the end.

## Command

**When.** "Wrap an action as an object so you can queue it, log it, undo it, or
run it later."

**Structure.**
<pre class="diagram">
   ┌─────────┐          ┌────────────┐         ┌──────────┐
   │ Invoker │ ────────▶│  Command   │────────▶│ Receiver │
   └─────────┘          │   execute  │         └──────────┘
                        └────────────┘
</pre>

**Repo example.** The In-Memory File System: `MkdirCommand`, `TouchCommand`,
`CdCommand` all implement `Command.execute(args, fs)`. The shell looks up a
command by name and invokes it — it has no idea what each one does. The ATM's
`Transaction` (Withdrawal/Deposit/BalanceInquiry) is the same pattern with a
different vocabulary.

**Gotcha.** Each command should be self-contained — it captures its arguments
on construction. If you find yourself passing five context variables into
`execute`, you've leaked detail.

## Composite

**When.** "A tree where you want to treat a single leaf and a whole subtree the
same way."

**Structure.**
<pre class="diagram">
                   ┌──────────────────┐
                   │  Component (iface)│
                   └─────────┬────────┘
                  ┌──────────┴──────────┐
                  ▼                     ▼
            ┌─────────┐           ┌──────────┐
            │  Leaf   │           │ Composite│ ─── children: List<Component>
            └─────────┘           └──────────┘
</pre>

**Repo example.** In-Memory File System: `File` (leaf) and `Directory`
(composite, holds children) both implement `FileSystemNode`. The shell walks
paths without caring which one each segment is.

**Gotcha.** Operations on the composite often recurse. Watch your depth — and
your performance, if the tree is wide.

## Chain of Responsibility

**When.** "Hand a request along a chain until something handles it. The caller
doesn't know which link will act."

**Structure.**
<pre class="diagram">
   request ─▶ HandlerA ─▶ HandlerB ─▶ HandlerC ─▶ (dropped if no match)
                  │           │           │
                  ▼           ▼           ▼
                handles?   handles?   handles?
</pre>

**Repo example.** Logging Framework. `DebugProcessor → InfoProcessor →
WarningProcessor → ErrorProcessor`. Each one handles only its own level and
forwards everything else. Each can also carry its own appender, so ERROR can go
to a file while everything else hits the console.

**Gotcha.** Mind the *terminator*. If the chain falls off the end, what
happens? Silent drop is sometimes fine (logging); sometimes you want a
"default" handler at the end (HTTP 404).

## Singleton

**When.** "There must be exactly one of these, globally."

**Structure (the thread-safe enum form).**
```java
public enum AppConfig {
    INSTANCE;
    public String dbUrl() { /* … */ }
}
```

**Repo example.** Singletons are deliberately sparse in this book — most
services that look "singleton-y" are just dependency-injected. Use it for true
resources: a connection pool, a metrics registry.

**Gotcha.** Singletons are global state with a polite name. They make testing
harder (you can't substitute fakes) and mask hidden coupling. Reach for them
only when "exactly one" is a real invariant — never as a shortcut for "I don't
want to pass it around."

## Decorator

**When.** "Add behavior to an object at runtime without subclassing."

**Structure.**
<pre class="diagram">
   ┌───────────┐        ┌──────────────────┐
   │ Component │◀──────│ Decorator (wraps)│
   └───────────┘        └────────┬─────────┘
         ▲                       │ delegate + extra behavior
         │                       ▼
   ┌────────────┐         ┌──────────────┐
   │   Concrete │         │  Decorator2  │
   └────────────┘         └──────────────┘
</pre>

**Repo example.** Not heavily used in this book — but the canonical case is the
Java I/O streams (`BufferedReader` wraps `FileReader` wraps `InputStreamReader`)
and rate-limiting / caching wrappers around a service interface.

**Gotcha.** Decorator and Strategy can look similar. Strategy *replaces* the
algorithm; Decorator *adds* a layer around the existing one. If you stack five
decorators, you've reinvented middleware — and that's fine, but say so.

## Facade

**When.** "Hide a tangle of subsystems behind one simple interface."

**Repo example.** The `Logger` class in the Logging Framework is the facade.
Internally it's a chain of processors with appenders; externally it's just
`logger.info(...)`. The `RentalService` is a facade over the storage,
notifications, and pricing strategy.

**Gotcha.** A facade can quickly become a god class. If your facade has 30
methods, it's not a facade anymore — split it.

## Picking the right pattern: a one-page decision guide

| If the problem… | Pattern |
|---|---|
| swaps algorithm at runtime | Strategy |
| has different "modes" with different legal actions | State |
| notifies listeners on events | Observer |
| picks a concrete type from input | Factory |
| constructs a complex object with optionals/invariants | Builder |
| treats an action as a first-class value (queue/undo/log) | Command |
| has a tree of leaves and branches sharing an API | Composite |
| passes a request through handlers until one handles it | Chain of Responsibility |
| guarantees exactly-one resource | Singleton (sparingly) |
| layers behavior dynamically | Decorator |
| presents one simple front to a tangled subsystem | Facade |

## Anti-patterns to call out

Even more useful than knowing patterns is knowing **when not to use them**.

- **Pattern stacking.** "It's a Strategy of Visitors decorated by a Chain of
  Responsibility." Step back. Pick the one pattern that names the dominant
  axis of change.
- **Singletons as global state.** If you reach for a singleton because passing
  the dependency is annoying, the design is the smell, not the dependency.
- **AbstractFactoryBuilderFactory.** A factory whose only job is to construct
  another factory exists in some Java codebases. It is never the answer.
- **Observer where a `for` loop will do.** If you only ever have one listener,
  Observer is ceremony.
- **Inheritance for code reuse.** The only legitimate reason to extend a class
  is *is-a*. For "I want these helpers," use composition.

<div class="revision" markdown="1">

**Revision card — Patterns Toolkit**

- **Default to plain OOP.** Patterns earn their keep when they name a *recurring*
  source of change.
- **One signature pattern per design.** Defend it in one sentence.
- **Map a problem shape → pattern:** runtime algorithms → Strategy; modal
  behavior → State; events → Observer; chain processing → CoR; tree of
  same-kind nodes → Composite; actions as values → Command.
- **The "anti-cheat sheet" your interviewer is checking:** no pattern stacking,
  no fake singletons, no inheritance-for-reuse.

</div>
