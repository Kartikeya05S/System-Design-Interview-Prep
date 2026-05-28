# Scaling ATM to a Bank's ATM Network

The single-machine LLD is correct as-is — a physical ATM is one user at a
time. The interesting scaling concerns live at the **network** level: tens
of thousands of ATMs talking to core banking, with strict consistency,
auditability, and fraud detection.

## What changes

- **N ATMs** (e.g., 20,000) connecting to **core banking**.
- **Cross-bank withdrawals** via interchange networks (Visa Plus, Cirrus).
- **Strict CP**: never debit the account if the cash didn't dispense.
- **Audit trail** for every action — regulatory requirement.
- **Real-time fraud detection**.

## Back-of-envelope

| Quantity | Estimate |
|---|---|
| ATMs | 20K |
| Transactions per ATM per day | ~150 |
| Total transactions per day | **3M** → ~35 TPS average, ~150 TPS peak |
| Avg session duration | 30 seconds |
| Account update latency budget | < 2 sec |

Low throughput, high stakes. The interesting bit is **money correctness
under failure**.

## High-level design

<pre class="diagram">
                                       ┌──────────────────────┐
   ATM ── secure session ──▶ Gateway ─▶│  Transaction service │
                                       └──────────┬───────────┘
                                                  │ 2-phase, idempotent
                                       ┌──────────▼───────────┐
                                       │  Core banking (SQL,  │
                                       │  ACID, replicated)   │
                                       └──────────────────────┘
                                                  │
                                                  ▼
                                       ┌────────────────────────┐
                                       │ Fraud & audit pipeline │
                                       │   (Kafka → projections)│
                                       └────────────────────────┘
</pre>

## The interesting problem: cash-or-debit

A withdrawal that **debits the account** but **fails to dispense cash** is
the worst-case outcome. The standard pattern is a **two-phase transaction**
with an explicit reversal:

```text
1. ATM:    request hold ($100) → core banking puts a HOLD on the account
                                  (idempotent: keyed by atmTxnId)
2. Core:   acks hold
3. ATM:    dispense the cash (physical)
4. ATM:    confirm/commit (or rollback if mechanical failure)
5. Core:   convert HOLD to DEBIT (commit) or release (rollback)
```

If the ATM crashes between (3) and (4), a reconciliation job sweeps stale
holds after T minutes and asks the ATM (or a human) what happened.

Every step carries a **client-supplied transaction id** so retries (network
glitch between any pair of steps) don't create double-debits.

## State pattern still wins

The LLD's State pattern translates one-to-one to the networked version: the
session lives on the ATM (offline-capable for brief network blips), and the
cloud-side `Transaction` is a separate authoritative object. The State
pattern's clarity is preserved.

## Cross-bank withdrawals

A withdrawal at Bank A's ATM with Bank B's card flows through an
**interchange network**:

```text
ATM(A) → Bank A switch → Interchange (Visa/MasterCard) → Bank B core
                                                              │
                                                              ▼ funds OK?
                                       Bank A receives ack, dispenses, settles later
```

The settlement is **eventual** — the actual money flow between banks happens
in batches (sometimes nightly). The cardholder sees the debit immediately;
inter-bank reconciliation runs in the background.

## Fraud and audit

Every event (insert card, PIN attempt, dispense, balance inquiry) goes to
Kafka. Two consumers:

- **Fraud detector**: per-card velocity (multiple withdrawals across
  geographies in minutes → flag), unusual amounts, blocked-list match.
  Decisions are *advisory at first*; high-confidence triggers card block.
- **Audit projection**: immutable log of every transaction with all metadata
  (ATM id, timestamp, request id, outcome). Regulatory.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Two-phase HOLD → DEBIT | Money-correct under any single failure | Holds need a sweeper |
| Idempotency at every hop | Retries safe | Server must remember txn ids |
| State pattern on the ATM | Single-user clarity preserved | Same as the LLD |
| Async fraud + audit | Low-latency happy path | Reactive (not preventive) for some attacks |

<div class="revision" markdown="1">

**Revision card — ATM Network**

- **HOLD → confirm-or-reverse** prevents the "debited but no cash" disaster.
- **Idempotency keys** on every step. Reconciliation sweeps stale holds.
- The **State pattern in the LLD scales unchanged** — session is local to
  the ATM; core banking is the system of record.
- Cross-bank flows through **interchange networks**; settlement is eventual.
- **Fraud + audit on Kafka**, async, never block the happy path.

</div>
