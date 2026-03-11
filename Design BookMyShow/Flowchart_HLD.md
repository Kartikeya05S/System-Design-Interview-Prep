# BookMyShow Flow Chart & HLD

## User Flow Chart (Booking Journey)

```mermaid
flowchart TD
  A[User opens app] --> B[Select city]
  B --> C[Browse movies & shows]
  C --> D[Select theatre + showtime]
  D --> E[View seat map]
  E --> F[Select seats]
  F --> G[Lock seats for TTL]
  G --> H[Payment]
  H -->|Success| I[Confirm booking]
  H -->|Fail/Timeout| J[Release lock]
  I --> K[Ticket issued + notification]
  J --> E
```

## High-Level Design (Scalable Architecture)

```mermaid
flowchart LR
  U[Users (Web/Mobile)] --> CDN[CDN for static assets]
  CDN --> GW[API Gateway / WAF]

  GW --> AUTH[Auth Service]
  GW --> SEARCH[Search Service]
  GW --> CATALOG[Catalog Service]
  GW --> SHOWS[Show & Seat Service]
  GW --> BOOK[Booking Service]
  GW --> PAY[Payment Service]
  GW --> NOTIF[Notification Service]

  AUTH --> USERDB[(User DB)]
  SEARCH --> ES[(Search Index)]
  CATALOG --> MOVIEDB[(Movie/Show Metadata DB)]
  SHOWS --> SEATDB[(Seat Inventory DB)]
  BOOK --> BOOKDB[(Booking DB)]
  PAY --> PAYDB[(Payment DB)]
  NOTIF --> MQ[(Message Queue)]

  BOOK --> CACHE[(Redis Seat Lock Cache)]
  SHOWS --> CACHE

  PAY --> PSP[Payment Gateway/PSP]
  NOTIF --> SMS[SMS/Email Push]
  NOTIF --> SMS

  subgraph Scale
    GW --> LB[Load Balancer]
    LB --> SVC[Auto-scaling Microservices]
  end
```

### Notes for Scale (Millions of Users)
- CDN serves static content close to users for low latency.
- API Gateway/WAF handles rate limiting, auth, and traffic spikes.
- Search index enables fast keyword/tag queries.
- Redis handles seat-locking with TTL to prevent double booking.
- Services scale horizontally behind load balancers.
- Message queue offloads notifications and background tasks.
