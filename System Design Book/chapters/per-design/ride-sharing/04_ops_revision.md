# Part IV — Operations

## Chapter 21 — Failure modes in detail

### 21.1 Location ingest backlog

**Scenario.** A regional location-ingest gateway is overloaded
during rush hour. Drivers' updates queue up.

**Detection.** Per-region ingest lag rises.

**Mitigation:**
1. **Auto-scale ingest tier**; it's stateless.
2. **Skip stale updates** — if a ping is >30s old by the time we
   process it, drop it.
3. **Reduce ping frequency** dynamically — drivers ping every
   6s instead of 4s in degraded mode.

**Worst case.** Matching uses slightly stale locations (drivers
seem 100m off from where they really are). Acceptable; nobody
notices.

### 21.2 Geo-index shard outage

**Scenario.** A Redis shard holding 1000 cells in one neighborhood
fails over.

**Detection.** Per-shard health check fails.

**Mitigation:**
1. **Replica takes over** in ~30s.
2. **Matching falls back** to slightly stale data on the affected
   cells (the replica was a few seconds behind).
3. **Drivers' next pings** repopulate the new primary.

**Worst case.** 30 seconds of matching uses slightly stale data.
Acceptable.

### 21.3 Driver CAS retry storm

**Scenario.** A particularly popular pickup location (concert
ending) has hundreds of rider requests for the same driver.

**Detection.** CAS-failure rate spikes; matching latency rises.

**Mitigation:**
1. **Bounded retry**: after K (e.g., 10) failed CAS attempts,
   give up and report no driver available.
2. **Geographically distribute the search**: query a wider radius
   to find more candidates.
3. **Show "no drivers available"** to the user with a "we'll
   notify you when one arrives" option.

### 21.4 Payment service failure post-trip

**Scenario.** Trip completes; payment service is down.

**Mitigation:**
1. Trip status = COMPLETED; payment status = PENDING.
2. Async retry queue picks it up later.
3. **Eventually consistent charge** — the rider may see the charge
   on their card the next day.
4. **Idempotency by trip_id** ensures no double-charge.

## Chapter 22 — Monitoring

### 22.1 Golden signals

| Signal | Threshold |
|---|---|
| Match latency p99 | < 5 sec |
| Location-write p99 | < 50 ms |
| Driver claim CAS failure rate | < 5% |
| Trip-state transition errors | < 0.1% |
| Payment success rate | > 99% |
| Geo-index replication lag | < 30 sec |

### 22.2 Per-region metrics

| Metric | Why |
|---|---|
| Drivers online per region | Supply visibility |
| Requests per region | Demand visibility |
| Surge multiplier per zone | Surge model validation |
| Per-cell QPS | Hot cell detection |
| Cancellation rate | UX quality |

## Chapter 23 — Capacity planning

### 23.1 Scale drivers

| Component | Driver | When to scale |
|---|---|---|
| Location ingest gateways | Pings/sec | CPU > 60% per pod |
| Geo-index (Redis) | Cell QPS | Per-cell ops/sec |
| Matching service | Match QPS | CPU > 60% |
| Driver status KV | Match QPS × retries | Memory; CAS QPS |
| Trip DB | Trip rate × retention | Storage |
| WebSocket gateways | Concurrent connections | Connection count |

### 23.2 Cost

At 5M active drivers, 50K matches/sec peak:

| Component | $/month |
|---|---|
| Location ingest (per-region pods) | ~$30K |
| Geo-index (Redis × 4 regions) | ~$60K |
| Matching service | ~$20K |
| Trip DB (sharded SQL) | ~$50K |
| Kafka cluster | ~$15K |
| WebSocket gateways | ~$40K |
| Payment integrations | ~$variable |
| **Total** | **~$215K/month** |

Per-trip cost: **~$0.001** in infrastructure. Vastly cheaper than
the human-side cost of the ride.

# Part V — Comparison and Revision

## Chapter 24 — How real systems are built

### 24.1 Uber

Public engineering blog posts describe:
- **Geohash + Quadtree hybrid** for the geo-index. Quadtrees for
  finer spatial structure in dense urban areas.
- **DISCO** (Dispatching System) was Uber's matching system —
  optimized for combinatorial matching (multiple riders, multiple
  drivers, picking the global optimum).
- **Per-region clusters** with cross-region failover.
- **Cassandra** for trip storage at petabyte scale.

### 24.2 Lyft

- **Similar architecture** to Uber, with somewhat different
  trade-offs.
- **Real-time event streaming** through Kafka for everything
  downstream.

### 24.3 Bolt / Ola

- Similar architectures; less public detail.
- Generally more focus on cost optimization (lower margin
  markets).

### 24.4 What the patterns reveal

Across all four:

- **Geohash + neighbor lookup is universal** for "nearby" search.
- **Atomic driver claim** is mandatory.
- **Per-region clusters** isolate regional failures.
- **Event-driven downstream** for fare, surge, analytics.

## Chapter 25 — Interview cheat sheet

### Minutes 0–5: clarify
- "Riders, drivers, trip lifecycle, surge, payment."
- "Sub-5s match latency; no double-booking; per-region."
- "Scale: 1.25M location pings/sec; 50K matches/sec peak."

### Minutes 5–10: back-of-envelope
- "Location is the dominant write; matching is medium."
- "Per-region; hot regions need sub-sharding."
- "40 TB/yr including location traces."

### Minutes 10–25: high-level design
- Draw: location ingest → geo-index (Redis cells).
- Draw: matching → CAS on driver → trip DB → Kafka.
- Draw: WebSocket gateways for live updates.

### Minutes 25–40: deep dives
- **Geohash cells** with neighbor lookup.
- **Atomic CAS on driver status** for no double-booking.
- **Versioned trip rows** for safe state transitions.
- **Surge as a stream-processing problem** (1-min Flink window).

### Minutes 40–45: wrap up
- 10× scale → more shards.
- 100× scale → per-region clusters with cross-region failover.
- Failures: shard down → replicas; CAS storm → bounded retry;
  payment failure → async reconcile.
- Out of scope: pooling, scheduled rides.

### What earns "great" vs "good"
- **Geohash cells + 8-neighbor lookup** explicitly.
- **CAS on driver status** as the atomic claim.
- **Versioned trip rows** with conditional UPDATE.
- **Surge as a stream-processing problem** rather than synchronous.
- **Per-region clusters** with cross-region patterns.

## Chapter 26 — Revision card

<div class="revision" markdown="1">

**Revision card — Ride Sharing**

**Three numbers**
- 1.25M location pings/sec globally; 50K matches/sec peak.
- 40 TB/year including location traces.
- 4-second ping interval; geohash level 6 (~1.2 km cells).

**LLD**
- 6 entities: Rider, Driver (status), Trip (status), Location,
  + 2 strategies.
- **Strategy × 2** for matching + pricing; **State** for trip
  lifecycle.
- `synchronized requestRide` for atomic driver claim.

**HLD architecture**
- **Per-region geohash6 cells** in Redis ZSETs; only the latest
  driver location kept.
- **Matching service** queries cell + 8 neighbors; runs CAS on
  driver status; retries to next candidate on failure.
- **Trip state machine** in SQL with `status_version`-based
  optimistic locking.
- **Surge pricing** computed by Flink streaming in 1-min windows;
  cached in Redis with TTL.
- **WebSocket gateways** push live updates to both parties.
- **Kafka** for all downstream events (fare, surge, audit,
  notifications).

**Failure modes**
- Ingest backlog → stale locations, mostly invisible.
- Geo-index shard down → replica; minor staleness.
- CAS retry storm → bounded retry, "no driver" UX.
- Payment fails → async reconcile.

**Trade-off summary**
1. Geohash buckets → constant-time geo queries.
2. Atomic CAS on driver → no double-booking.
3. Versioned trip rows → safe state transitions.
4. Stream-processing surge → fresh-enough, cheap.
5. Per-region clusters → isolation.
6. Kafka downstream → decoupled side effects.

</div>

## Chapter 27 — Elevator pitch

> *"Drivers ping their location every 4 seconds; the regional
> ingest tier writes them into Redis geohash-level-6 cells (one
> ZSET per cell). A rider request hits the matching service,
> which queries the rider's cell + 8 neighbors, ranks candidates
> by distance, and runs an atomic CAS on each driver's status
> until one succeeds. The trip lives in a sharded SQL row with
> versioned optimistic locking. Trip events flow to Kafka,
> driving fare/surge/notifications/audit. WebSocket gateways
> push live updates to both parties. Surge is computed by a
> 1-min Flink window per zone, cached in Redis."*

Recite that — the design is covered.
