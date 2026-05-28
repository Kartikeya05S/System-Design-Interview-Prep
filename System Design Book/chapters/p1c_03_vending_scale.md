# Scaling Vending Machine to a Connected IoT Fleet

One machine is a state machine; a vending company is **100,000 machines
phoning home** with inventory, sales, faults, and a cloud-side platform that
restocks them efficiently and predicts demand.

## What changes

- Each machine is now an **IoT device** with intermittent connectivity (LTE).
- Cloud receives **events** (sale, restock, fault, tamper, temperature).
- Restocking is **optimized**: routes, predictions, priorities.
- **Telemetry dashboards** for operators.
- Remote control: **disable a machine**, push a new price list.

## Back-of-envelope

| Quantity | Estimate |
|---|---|
| Machines | 100K |
| Events per machine per day | ~200 (sales, heartbeats, faults) |
| Total ingest QPS | ~230 /sec; bursts higher |
| Inventory snapshot per machine | ~2 KB |
| Telemetry retention | 30 days hot, 1 year cold |

Low QPS by HLD standards — the interesting problem is the **edge** (devices
disconnect, send out-of-order), not the throughput.

## High-level design

<pre class="diagram">
   machine ──MQTT─▶ ┌───────────────┐  ┌──────────────┐
                    │ Device gateway│─▶│ Kafka events │
                    └───────────────┘  └──────┬───────┘
                                              │
                ┌─────────────────┬───────────┴─────────┬──────────────┐
                ▼                 ▼                     ▼              ▼
         ┌────────────┐   ┌───────────────┐    ┌──────────────┐ ┌──────────┐
         │ Inventory  │   │ Fault detector│    │ Sales mart   │ │ Routing  │
         │ projection │   │  + alerts     │    │ (warehouse)  │ │ planner  │
         └────────────┘   └───────────────┘    └──────────────┘ └──────────┘
</pre>

Three projections of the same event log: inventory state, fault detection,
analytics. The same CDC-style pattern as Inventory in Part II.

## The interesting twist: edge consistency

Machines disconnect. When they reconnect, they need to:

- **Replay** their pending events in order.
- **Reconcile** their local state with the cloud's expected state.
- **Pull** any commands queued for them (price update, disable).

The cleanest model is **events with monotonic device-local sequence numbers**.
The cloud accepts them in any order, sorts on `(deviceId, seq)`, and the
projection is **idempotent under reorder**:

```text
SaleEvent       { device, seq, sku, qty, price, ts }
RestockEvent    { device, seq, sku, qty, by_who, ts }
FaultEvent      { device, seq, code, severity, ts }
Heartbeat       { device, seq, on_hand_snapshot, cash_float, ts }
```

The **heartbeat snapshot** is the safety net: if events are lost, the next
heartbeat re-establishes ground truth. Real IoT systems lean on this heavily.

## Predictive restocking

A separate consumer trains a tiny per-machine model on sales history; emits
"will need restock by X" predictions. The routing planner ingests these
plus driver schedules and computes optimal routes (vehicle-routing problem,
solved approximately).

Both are **pure consumers** of the event stream — the vending machine, the
device gateway, and the inventory projection are oblivious.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| MQTT for ingress | Lightweight, designed for unreliable links | One more protocol |
| Per-device sequence numbers | Idempotent under reorder | Devices must persist seq across reboots |
| Heartbeat snapshots | Recover from lost events | Slight bandwidth cost |
| Event-sourced cloud state | Replayable, debuggable | Storage |

<div class="revision" markdown="1">

**Revision card — Connected vending fleet**

- **MQTT → Kafka → projections.** Events drive everything.
- **Per-device sequence numbers** keep ingest idempotent under reorder.
- **Heartbeat with on-hand snapshot** is the ground-truth fallback.
- **Predictive restocking** and **fault alerts** are independent consumers.
- The in-machine LLD is **unchanged**; the cloud platform wraps around it.

</div>
