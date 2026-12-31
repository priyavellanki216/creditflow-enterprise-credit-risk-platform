# How an application becomes a decision

## System

```mermaid
flowchart TD
  Staff[Officer, reviewer or admin] --> GW[Nginx and Angular]
  GW --> API[Application API]
  API --> P[Financial profile]
  API --> DB[(PostgreSQL)]
  DB --> W[Decision worker]
  W --> DB
  W --> R[Risk evaluation]
  W --> C[(Redis)]
  W <--> Q[Optional SQS]
  API --> S[Optional S3 audit export]
```

The gateway serves one origin, applies IP quotas and keeps internal calls private. Application owns access, profile revisions and policy changes. Profile validates the synthetic financial contract independently over HTTP. Risk is a pure deterministic function. Decision handles delivery, retry scheduling and atomic finalization. The API also validates input before dispatch and owns human decisions so they can lock the same loan row. The services share a schema and one versioned artifact. This simplifies local transactions but couples releases and gives each JVM more database access than necessary.

## Components

```mermaid
flowchart TD
  Chain[JWT and endpoint filters] --> Auth[Auth controller]
  Auth --> JPA[Accounts via JPA]
  Chain --> Loans[Loans controller]
  Loans --> JDBC[JdbcTemplate]
  Loans --> V[Profile validation]
  Timer[Scheduled poll] --> Worker[Worker transaction]
  Worker --> JDBC
  Worker --> Rules[Rules.evaluate]
  Worker --> Cache[Versioned policy cache]
```

SERVICE selects exposed routes and polling. The default all mode calls the rules directly and relies on MVC validation. Segregated services still initialize the same application context. Redis stores versioned policies for ten minutes. Cache failure falls back to the database. Use an isolated Redis instance per database and clear it after a database restore.

## Relationships

```mermaid
erDiagram
  ROLES ||--o{ USERS : grants
  USERS ||--o{ LOANS : submits
  LOANS ||--|{ PROFILES : revisions
  PROFILES ||--|| EVENTS : schedules
  POLICIES ||--o{ EVENTS : governs
  EVENTS ||--o| EVALUATIONS : produces
  EVALUATIONS ||--|{ DECISIONS : supports
  USERS o|--o{ DECISIONS : reviews
  USERS o|--o{ AUDIT : acts
  LOANS o|--o{ AUDIT : records
```

V1 uses UUID identifiers, an identity policy version and a composite (loan, revision) profile key. Unique owner plus request key resolves concurrent submissions. The SHA-256 digest compares the serialized profile including decimal scale. Reuse the identical payload on retried creates. The same key after a revision still returns the original loan. A profile, event, transition and audit entry commit together. Changing an application locks its row, checks the supplied revision, increments it and keeps all prior records. The current status is denormalized for queue reads. The partial due-time index supports polling. Decisions are unique per event and kind. No delete API exists. Audit rows are append-only by convention, without database immutability guarantees.

## API interactions

```mermaid
sequenceDiagram
  participant UI
  participant Gateway
  participant API
  participant Profile
  UI->>Gateway: Register or sign in
  Gateway->>API: POST auth
  API-->>UI: Login issues role and JWT
  UI->>Gateway: Submit with bearer and key
  Gateway->>API: POST loans
  API->>Profile: Validate with internal key
  Profile-->>API: Valid
  API-->>UI: Committed loan ID
  UI->>API: Refresh details via gateway
  API-->>UI: State, risk, decisions, activity
```

## Processing

```mermaid
sequenceDiagram
  participant DB
  participant Worker
  participant Risk
  participant Reviewer
  Worker->>DB: Lock due event, skip locked
  Worker->>Risk: Profile and pinned thresholds
  alt Evaluation succeeds
    Risk-->>Worker: Risk, DTI and codes
    Worker->>DB: Commit evaluation, decision, state and audit
    opt Manual review
      Reviewer->>DB: API locks revision and appends decision
    end
  else Evaluation fails
    Worker->>DB: Retry in 2 or 4 seconds
    Worker->>DB: Third failure moves to DEAD
  end
```

Local polling processes up to 80 records per tick, each in its own transaction. The lock spans the risk call. In SQS mode a relay sends event IDs, marks SENT and republishes after two minutes without completion. A crash between send and commit can duplicate delivery. Only SENT events can be claimed by message. Acknowledgment follows commit. Evaluation failures use the same database backoff and admin retry path. Unhandled delivery failures use the SQS redrive policy. A persistent database failure can block progress independently of evaluation retries. Monitor both queues.

## Deployment

```mermaid
flowchart TD
  ALB[Existing HTTPS ALB] --> Nginx
  subgraph Private Fargate task
    Nginx --> App[Combined Spring process]
  end
  App --> RDS[(RDS PostgreSQL)]
  App --> Redis[(ElastiCache)]
  App --> SQS
  SQS --> DLQ
  App --> S3
  Nginx --> Logs[CloudWatch]
  App --> Logs
```

Compose runs four JVMs. The optional AWS footprint uses the combined process and an Nginx sidecar on the same task. For production isolation, split IAM roles, network rules and database grants before separating deployments.
