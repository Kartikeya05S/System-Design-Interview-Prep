# Scaling Elevator to a Smart Building Network

The LLD simulates one building. A real elevator company (Otis, KONE) runs a
**fleet** spread across thousands of buildings, with cloud-side analytics,
predictive maintenance, and traffic-pattern learning. The interesting
scaling concerns are at the cloud-side fleet management layer.

## What changes

- **N buildings** (thousands), each with a local controller running the
  LLD-style dispatcher.
- **Telemetry** streams up to a cloud platform.
- **Predictive maintenance** — detect "this motor is about to fail" before
  it does.
- **Traffic-pattern learning** — peak-hours, lunch rushes, after-school.
- **Service alerts** to dispatchers and on-call crews.

## Back-of-envelope

| Quantity | Estimate |
|---|---|
| Buildings | 50K |
| Elevators per building (avg) | 4 → 200K elevators |
| Sensor samples per elevator per second | 5 (motor temp, current, vibration, position, door state) |
| Total telemetry QPS | **1M /sec** |
| Per-sample size | 100 B |
| Bandwidth | ~100 MB/s ingress |
| Retention | 90 days hot, 5 years cold |

## High-level design

<pre class="diagram">
   building controller (LLD-style) ── MQTT ─▶ ┌──────────────────┐
   (real-time dispatch happens locally)        │ Telemetry gateway│
                                                └──────┬───────────┘
                                                       │
                                                       ▼
                                              ┌─────────────────┐
                                              │ Kafka (per-     │
                                              │ building topic) │
                                              └────┬────────────┘
                                                    │
              ┌─────────────────┬────────────────────┼────────────────────┐
              ▼                 ▼                    ▼                    ▼
       ┌────────────┐  ┌──────────────┐    ┌─────────────────┐  ┌──────────────┐
       │ Predictive │  │ Traffic-     │    │ Time-series DB  │  │ Alerts +     │
       │ maintenance│  │ pattern ML   │    │ (Cassandra /    │  │ dispatcher   │
       │ ML         │  │              │    │ InfluxDB)       │  │ dashboard    │
       └─────┬──────┘  └──────────────┘    └─────────────────┘  └──────────────┘
             │ "this motor will fail in ~14 days"
             ▼
       ┌───────────────────┐
       │ Service work order│
       └───────────────────┘
</pre>

## The interesting problems

### Real-time dispatch stays local

The LLD's dispatcher belongs in the **building controller**, not the cloud.
Real-time decisions (which elevator goes to the requested floor) must
survive a network outage and respond in ~50ms. The cloud is for *analytics,
not control*.

This is a recurring pattern in IoT: keep latency-sensitive control on the
edge; ship telemetry to the cloud for non-real-time intelligence. Same
shape as the connected vending fleet.

### Predictive maintenance

Each elevator's sensors stream to its building's Kafka topic. A per-
elevator ML model trained on historical data + maintenance records scores
each new sample for "anomaly probability". Persistent anomaly → schedule
inspection.

The model is light enough to run on the cloud per stream; the action (open
work order, dispatch a technician) is a downstream consumer.

### Traffic-pattern learning

Office buildings see a lunch rush; residential, an after-work peak. The
cloud learns these patterns and **pushes scheduling hints back to the
building controller**:

```text
"Between 11:30 and 13:00, park 2 of the 4 elevators on lobby/1F when idle."
```

The dispatcher's scoring function (the LLD's `calculateScore`) gains a new
input: a *bias toward the lobby* at certain times. The LLD's Strategy
abstraction handles this cleanly — swap `calculateScore` with the
time-aware variant.

### Fleet-wide rollouts

Pushing new dispatcher firmware to 200K elevators safely:

- **Canary fraction**: 1% of buildings; observe for a week.
- **Stage**: 10% → 50% → 100% over a month.
- **Per-elevator rollback** triggered by an anomaly detector that compares
  the canary's metrics to its peers.

## What the LLD taught that still matters

- **One thread per elevator** scales down to actual hardware: each elevator
  is its own microcontroller. The simulation maps cleanly to reality.
- **LOOK / SCAN scheduling** is still the right algorithm; the variants
  add bias toward learned hotspots.
- **Observer pattern** survives as the telemetry stream.

## Trade-offs

| Choice | Take | Pay |
|---|---|---|
| Local control + cloud analytics | Real-time survives outages | Two systems to operate |
| Per-elevator ML | Personalized maintenance | Many models to train |
| Time-of-day scheduling hints | Better service in known peaks | Bad model can degrade UX |
| Canary firmware rollout | Safe at fleet scale | Slow rollouts |

<div class="revision" markdown="1">

**Revision card — Smart elevator fleet**

- **Real-time dispatch stays on the building controller** (LLD design
  unchanged). Cloud is analytics + intelligence, not control.
- **Predictive maintenance** is a Kafka consumer running per-elevator ML.
- **Traffic-pattern hints** feed back to the dispatcher's Strategy.
- **Canary firmware rollouts** with per-elevator rollback.
- The IoT pattern: **edge for latency, cloud for learning**.

</div>
