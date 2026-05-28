<div class="title-page">
<div class="title">System Design Mastery</div>
<div class="subtitle">From Classes to Clusters — 23 Designs, from Clean OOP to Production Scale</div>
<div class="edition">A hands-on companion in the style of the System Design Interview series</div>
</div>

# Preface

Most system-design resources sit at one of two altitudes. Low-level design (LLD)
books teach you clean classes and design patterns but stop at a single machine.
High-level design (HLD) books teach you to scale to millions of users but treat
each service as a box you never open. Real engineers — and real interviewers —
live in both worlds, often in the same conversation.

This book takes a different path. Every chapter starts from **working code** — a
real, compiling implementation you can run — and then asks the natural next
question: *what happens when a million users show up?* We climb from the class
diagram to the cluster, one deliberate step at a time.

The result is a single mental model that connects a `synchronized` block to a
distributed lock, a `HashMap` to a sharded key-value store, and an in-process
`Observer` to a Kafka topic. That continuity is the point. When you can trace a
concept from one line of Java all the way to a globally distributed system, you
don't just pass interviews — you understand why the answers are what they are.

> **Who this is for.** Engineers with a few years of experience preparing to
> switch roles, who want production-level depth without research-paper density.
> Enough to understand deeply and to revise quickly later.

## How to use this book

- **Part 0 (Foundations)** gives you the two interview frameworks and two
  toolkits (patterns + distributed-systems concepts). Read it once; refer back
  often. Every later chapter leans on it.
- **Part I (LLD Masterclass)** sharpens object modeling and design patterns. Each
  chapter is built around one "signature" pattern and the problem's genuinely
  hard part.
- **Part II (HLD / Production)** scales ten of these designs to production using
  Alex Xu's four-step method. These are the canonical distributed-system
  interview questions.
- **Part III (Revision)** collects every chapter's one-page card plus selection
  guides and comparison tables — your night-before-the-interview pass.

Each chapter ends with a **revision card**: pattern, hard part, key trade-offs,
and the one diagram worth memorizing. To revise, read only the cards; dive into
a full chapter when a card stops being obvious.

> **A note on code.** Snippets are trimmed to the lines that matter. The full,
> compiling source for every design lives in the companion repository, organized
> one folder per design.

# Table of Contents

**Part 0 — Foundations**
- The LLD Interview Playbook
- The HLD Interview Playbook (and back-of-envelope math)
- Design Patterns Toolkit
- Distributed Systems Toolkit

**Part I — LLD Masterclass** *(ordered easy → hard, so each chapter builds on the last)*
1. Snake & Ladder — Builder, the warm-up.
2. Parking Lot — Strategy + the first concurrency lesson.
3. Vending Machine — a small state machine + change-making.
4. ATM — the textbook **State pattern**.
5. LRU Cache — the data-structure trick every cache leans on.
6. In-Memory File System — **Composite + Command**.
7. Logging Framework — **Chain of Responsibility** + appenders.
8. Splitwise — Strategy + balance bookkeeping.
9. Car Rental System — Strategy + Observer in one design.
10. Task Management System — clean service modeling.
11. Chess — polymorphism over conditionals.
12. Elevator System — real threads, real scheduling.
13. Thread Pool & Blocking Queue — raw concurrency primitives.

**Part II — HLD / Production System Design** *(foundations → capstones)*
14. Distributed Rate Limiter
15. URL Shortener
16. Notification System
17. Search Autocomplete (Typeahead)
18. Pub/Sub Messaging Queue — the messaging primitive everything else uses.
19. Search Engine
20. Q&A Platform (Stack Overflow)
21. Inventory Management at Scale
22. Ride-Sharing Service
23. Movie Ticket Booking — the consistency-and-flash-sale capstone.

**Part III — Revision & Reference**
- Pattern selection guide
- Concept → design index
- Comparison tables
- Collected revision cards
