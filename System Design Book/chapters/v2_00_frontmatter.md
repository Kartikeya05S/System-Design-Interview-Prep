<div class="title-page">
<div class="title">System Design Mastery</div>
<div class="subtitle">Volume 2 — Beyond the Basics</div>
<div class="edition">The chapters that take you from competent to stand-out</div>
</div>

# Preface

Volume 1 covers the **standard interview slate**: the 10 designs everyone
sees, the patterns everyone names, the math everyone does. It's enough to
walk into a 4 YOE round and hold your own against most candidates. Volume 2
is the second pass — the **gap-fillers and the depth** that separate strong
performances from average ones.

Three things go in here:

1. **Three LLD chapters** that round out the pattern toolkit — Tic-Tac-Toe
   (a clean minimal game model), Text Editor (the **Memento + Command**
   duo for undo/redo), and Deck of Cards / BlackJack (**Iterator + Strategy**).
   These show up as warmups, follow-ups, and "okay, now design X" pivots.

2. **Three HLD chapters** that are *very* commonly asked but missing from
   Volume 1's curated ten — **Chat (WhatsApp / Messenger)**, **News Feed
   (Twitter / Instagram)**, and **Web Crawler**. Each has a distinct
   architectural shape worth knowing.

3. **One Distributed-Systems Deep Dive** chapter that goes a level below
   most interviews and into territory many candidates *can't* discuss
   when pushed — **Raft consensus**, **CRDTs**, **vector clocks**, **stream-
   processing exactly-once**, **LSM-trees vs B-trees**, and the
   **2PC vs Saga** trade-off.

> **Read Volume 1 — Comprehensive Edition — first.** This book leans on
> the Foundations and HLD framework chapters there; it doesn't repeat
> them. The pattern, caching, sharding, and consistency cheat-sheets
> you've already internalized are the working vocabulary here. Volume 2
> also follows the **Comprehensive structure** — each new LLD chapter is
> followed by a short *"Scaling X to Production"* addendum, the same
> shape as Volume 1's 13 scale-ups.

## What this volume is and isn't

It **is** a focused gap-filler — the smallest set of chapters that takes
your interview readiness from ~80% to ~95% of what 4 YOE rounds at strong
product companies actually probe.

It **isn't** an attempt to cover every possible system. Video streaming
(YouTube), distributed file systems (Google Drive), distributed KV stores
(DynamoDB internals), and a dozen others get *partial* treatment in the
Deep Dive chapter or are mentioned in passing in Volume 1. If you've
internalized Volume 1 + Volume 2 and the Deep Dive, you have the
*vocabulary* to attempt those problems even if you've never seen them —
which is what 4 YOE interviewers are actually testing.

The remaining ~5% is hands-on production experience and war stories. No
book substitutes for that.

# Table of Contents

**Part IV — LLD Extensions** *(each chapter followed by its scale-up
addendum, Comprehensive-style)*
- Chapter 24: Tic-Tac-Toe — *and at multiplayer scale*
- Chapter 25: Text Editor with Undo/Redo (Memento + Command) — *and at
  collaborative-editor scale*
- Chapter 26: Deck of Cards & BlackJack (Iterator + Strategy) — *and at
  online card-room scale*

**Part V — HLD Frontier**
- Chapter 27: Chat System (WhatsApp / Messenger)
- Chapter 28: News Feed (Twitter / Instagram)
- Chapter 29: Web Crawler

**Part VI — Distributed Systems Deep Dive**
- Chapter 30: Raft, CRDTs, Vector Clocks, Streams, LSM, 2PC vs Saga
