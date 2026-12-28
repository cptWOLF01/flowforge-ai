# Components

```mermaid
classDiagram
 Workflows --> Vault
 Workflows --> Runs
 Vault --> Plan
 Runs --> Plan
 Worker --> Queue
 Worker --> Registry
 Queue --> Decisions
 Queue --> Runs
 Registry --> Expressions
 Registry --> Connectors
 Registry --> NodeExecutor
 History --> Queue
```

Catalogue entries define group, defaults, required properties, external effects and write risk. The editor requests this catalogue at runtime. Registry resolves typed configuration before dispatching a strategy. Extend Catalog and the local or remote dispatch strategy, then supply configuration tests, destination checks and a simulation case. The graph algorithm never needs connector-specific code to traverse successors.

The editor holds a versioned graph, selection, undo snapshots and one in-flight autosave. Server state uses TanStack Query. Save writes require the previous revision. If another session wins, export the current canvas before reloading to reconcile. A failed save blocks publish from that editor.

### Mapping

Paths accept named fields and numeric array indexes. Whole expressions preserve values. Embedded expressions render as text. Examples include `{{trigger.email | trim | lower}}`, `{{n1.body.items[0].id}}`, `{{variables.customerName}}` and `{{input.count | default:0 | number}}`. Defaults use JSON literals. Other conversions include string and boolean. Date Formatter takes an ISO date and Java date pattern. No evaluator receives executable code. Static validation checks graph ancestry. Missing runtime outputs fail resolution unless a default is supplied.
