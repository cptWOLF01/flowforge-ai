# Execution and recovery semantics

```mermaid
sequenceDiagram
 participant C as Client
 participant A as API
 participant P as PostgreSQL
 participant W as Worker
 C->>A: Submit version
 A->>P: Lock scope, validate, create run and trigger job
 P-->>A: Commit
 A-->>C: 202 with UUID
 W->>P: Lock available job and run, lease then commit
 W->>W: Resolve inputs and execute outside transaction
 W->>P: Check fence, checkpoint, emit events and queue successors
 A-->>C: SSE event, then refresh snapshot
```

Kahn traversal starts at the only trigger. A remaining positive indegree or unseen node rejects the plan. At runtime a node waits until all parents resolve. A matching edge supplies a keyed input. An inactive edge contributes nothing. A failed parent activates its error output and blocks ordinary ALL_ACTIVE joins. ANY_SUCCESS can use other successful parents once all finish. A merge receives an object keyed by predecessor ID even with one surviving branch. Other nodes receive a single input directly. No eligible inputs means SKIPPED. A failed node makes the run fail unless an explicit error successor succeeded. STOP terminates its branch. SPLIT fans one value out to linked successors.

```mermaid
flowchart LR
 T[Trigger] --> A
 T --> B
 T --> C
 A --> M[Merge by parent ID]
 B --> M
 C --> M
 M --> Report
```

```mermaid
stateDiagram-v2
 [*] --> QUEUED
 QUEUED --> RUNNING
 QUEUED --> PAUSED
 RUNNING --> WAITING
 WAITING --> RUNNING
 RUNNING --> PAUSED
 WAITING --> PAUSED
 PAUSED --> RUNNING
 RUNNING --> FAILED
 RUNNING --> NEEDS_REVIEW
 NEEDS_REVIEW --> RUNNING
 FAILED --> RUNNING
 RUNNING --> SUCCEEDED
 QUEUED --> CANCELLED
 RUNNING --> CANCELLED
 WAITING --> CANCELLED
 PAUSED --> CANCELLED
 NEEDS_REVIEW --> CANCELLED
```

Pause and cancel take effect in one run-locked transaction. The worker may finish an already leased operation during a pause. No new claims start until resume. Cancelling removes outstanding jobs, so a late completion cannot create downstream work. The external operation can still finish. Retrying resets skipped descendants and failed or uncertain steps. Successful steps keep their outputs. Restart creates a fresh execution of the original version and may repeat effects.

The worker leases for 45 seconds, renewing every 10. Completion locks the run, verifies lease, worker and fencing counter, then writes the attempt, checkpoint, logs, event and dependent work atomically. A transient safe failure uses bounded exponential delay and jitter, honoring numeric Retry-After. The default is three attempts, configurable with maxAttempts from one to five. Read retries are at least once. Review any unconfirmed mutation before explicitly trying again.
