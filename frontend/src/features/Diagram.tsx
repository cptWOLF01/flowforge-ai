import {
  Background,
  BaseEdge,
  Controls,
  Handle,
  MarkerType,
  Position,
  ReactFlow,
  ViewportPortal,
  getSmoothStepPath,
  type EdgeProps,
  type Node,
  type NodeProps,
} from "@xyflow/react";
import { label, pretty, type Graph, type Row } from "../api";
import { Glyph, Badge } from "../components/ui";
import { useState } from "react";
type Step = Graph["nodes"][number];
export const summaries: Record<string, string> = {
  "Ticket cancellation":
    "Confirm a booking cancellation, call the local ticket service and return a receipt or a review message. Demo only. No real cancellation or refund.",
  "File metadata validation":
    "Check a supplied file name and byte count against a 5 MB limit. Uses metadata only, without opening files or executing commands.",
  "Payment status notifications":
    "Validate a payment event, email a receipt or failure notice, and log other statuses. No charges are created.",
  "API data processing":
    "Fetch job listings, map the response to a jobs field and pass successful responses to the log.",
  "GitHub automation":
    "Validate incoming issue events and notify Discord only when an issue opens.",
  "Job alerts":
    "Fetch jobs on schedule, filter by location, remove duplicates and send an email digest.",
  "Customer registration":
    "Check an email address, add a customer to PostgreSQL and send a welcome email.",
  "Parallel report":
    "Fetch three API responses concurrently and merge the results into one report.",
  "Failure recovery":
    "Fetch data and retry a transient API failure before logging the result.",
};
export function example(g: Graph, modelSample?: Row) {
  const mocks: Row = {};
  for (const n of g.nodes) {
    if (
      n.type === "HTTP_REQUEST" &&
      n.config.url === "http://mock:8080/tickets/cancel"
    )
      mocks[n.id] = {
        statusCode: 200,
        body: { status: "CANCELLED", reference: "LOCAL-1001" },
      };
    else if (n.type === "HTTP_REQUEST")
      mocks[n.id] = {
        statusCode: 200,
        body: {
          items: [
            {
              title: "Java developer",
              location:
                g.nodes.find((x) => x.type === "ARRAY_FILTER")?.config.right ||
                "Pune",
            },
          ],
        },
      };
    else if (
      /^(SMTP_|SLACK_|DISCORD_|POSTGRES_|GITHUB_|TEXT_GENERATION|SUMMARISATION|CLASSIFICATION)/.test(
        n.type,
      )
    )
      mocks[n.id] = { simulated: true };
  }
  const fields: Row = {};
  if (g.nodes.some((n) => n.type === "LIST_ITEM")) {
    fields.index = 0;
    fields.items = ["red", "green", "blue"];
  }
  if (g.nodes.some((n) => n.config.left === "{{trigger.confirmDelivery}}")) {
    fields.confirmDelivery = true;
    fields.message = "Sample update";
  }
  if (
    g.nodes.some(
      (n) =>
        n.config.fields?.text === "{{trigger.text|trim}}" ||
        n.config.prompt === "{{trigger.text}}",
    )
  )
    fields.text = "  Project update  ";
  if (g.nodes.some((n) => n.type === "DATE_FORMATTER"))
    fields.date = "2026-02-17";
  if (
    g.nodes.some((n) =>
      ["TEXT_JOIN", "COUNT_ITEMS", "REMOVE_DUPLICATES"].includes(n.type),
    )
  )
    fields.items = ["red", "red", "blue"];
  if (
    g.nodes.some((n) =>
      ["TEXT_SPLIT", "TEXT_REPLACE", "BASE64_ENCODE"].includes(n.type),
    )
  )
    fields.text = "red,green,blue";
  if (g.nodes.some((n) => n.type === "ROUND_NUMBER")) fields.number = 12.345;
  if (g.nodes.some((n) => n.type === "JSON_PARSER"))
    fields.text = '{"status":"ready"}';
  if (mocks.cancelTicket?.body?.reference === "LOCAL-1001")
    fields.ticketId = "DEMO-1001";
  if (g.nodes.some((n) => n.config.left === "{{trigger.sizeBytes}}"))
    fields.fileName = "report.csv";
  for (const { type, config: c } of g.nodes) {
    if (type !== "IF") continue;
    const ref = /^\{\{(\w+)\.(?:body\.)?(\w+)\}\}$/.exec(c.left);
    if (!ref) continue;
    const [, source, key] = ref;
    const target = source === "trigger" ? fields : mocks[source]?.body;
    if (target && key !== "__proto__")
      target[key] =
        typeof c.right === "number"
          ? c.right + (c.operator === "gt" ? 1 : c.operator === "lt" ? -1 : 0)
          : c.right;
  }
  return {
    trigger: modelSample ?? {
      email: "demo@example.org",
      ...(g.nodes.some((n) => n.config.value === "{{trigger.status}}")
        ? { orderId: "TEST-100", amount: 49, status: "paid" }
        : { action: "opened", value: true }),
      ...fields,
    },
    mocks,
  };
}
function phase(t: string) {
  if (t.endsWith("_TRIGGER")) return "Trigger";
  if (t.startsWith("POSTGRES")) return "Storage";
  if (t.includes("WEBHOOK") || t === "SMTP_EMAIL") return "Delivery";
  if (t.startsWith("HTTP") || t.startsWith("GITHUB")) return "Request";
  return (
    (
      {
        VALIDATION: "Validation",
        IF: "Decision",
        SWITCH: "Routing",
        MERGE: "Merge",
        LOG: "Output",
        FILTER: "Filter",
        ARRAY_FILTER: "Filter",
        REMOVE_DUPLICATES: "Deduplication",
        TEXT_FORMATTER: "Report",
        TEXT_SPLIT: "Split",
        TEXT_REPLACE: "Clean",
        TEXT_JOIN: "Combine",
        COUNT_ITEMS: "Measure",
        LIST_ITEM: "Select",
        ROUND_NUMBER: "Calculate",
        BASE64_ENCODE: "Encode",
        DATE_FORMATTER: "Format",
        JSON_MAPPER: "Map",
        DELAY: "Wait",
      } as Row
    )[t] || "Transform"
  );
}
function title(n: Step) {
  if (n.type === "JSON_MAPPER") {
    if (n.id === "results") return "Collect results";
    if (n.id === "responseItems") return "Extract items";
    if (n.id === "report") return "Build report";
    if (n.id === "message") return "Trim text";
  }
  if (
    n.type === "VALIDATION" &&
    n.config.left === "{{trigger.confirmDelivery}}"
  )
    return "Confirm delivery";
  if (n.type === "TEXT_FORMATTER" && n.id === "display") return "Show result";
  if (n.type === "TEXT_FORMATTER" && n.id === "outgoing")
    return "Prepare message";
  const names: Record<string, string> = {
    TEXT_SPLIT: "Split text",
    TEXT_JOIN: "Join items",
    TEXT_REPLACE: "Replace text",
    COUNT_ITEMS: "Count items",
    LIST_ITEM: "Select item",
    BASE64_ENCODE: "Encode Base64",
    DATE_FORMATTER: "Format date",
    TEXT_FORMATTER: "Format text",
    JSON_MAPPER: "Map fields",
    SLACK_WEBHOOK: "Notify Slack",
    DISCORD_WEBHOOK: "Notify Discord",
  };
  if (names[n.type]) return names[n.type];
  const left = String(n.config.left || "");
  if (n.type === "VALIDATION" && left === "{{trigger.email}}")
    return "Check email";
  if (n.type === "VALIDATION" && left === "{{trigger.amount}}")
    return "Check amount";
  if (n.type === "SWITCH" && n.config.value === "{{trigger.status}}")
    return "Payment status";
  if (n.type === "SMTP_EMAIL") return "Send email";
  if (n.type === "LOG") return "Write log";
  if (n.type === "IF") return "Condition";
  return label(n.type);
}
function guide(n: Step) {
  if (n.type === "JSON_MAPPER" && n.id === "results")
    return "Collects the outputs of the active branches into one JSON object. Inspect this step after a test to see the final result.";
  if (n.type === "LIST_ITEM")
    return "Selects a list entry using the supplied index. The first item has index zero.";
  switch (n.type) {
    case "TEXT_SPLIT":
      return "Splits text into an array named items using the chosen separator.";
    case "TEXT_JOIN":
      return "Combines the incoming items into one text value.";
    case "COUNT_ITEMS":
      return "Returns the number of entries in the incoming list.";
    case "TEXT_REPLACE":
      return "Replaces every exact match in the supplied text.";
    case "BASE64_ENCODE":
      return "Encodes the incoming UTF-8 text as Base64.";
    case "ROUND_NUMBER":
      return "Rounds a number to the selected decimal precision.";
    case "WEBHOOK_TRIGGER":
      return "Receives a signed JSON payload. Use the sample trigger below to test without a sender.";
    case "MANUAL_TRIGGER":
      return "Starts when you run this workflow. Test input becomes the trigger payload.";
    case "SCHEDULED_TRIGGER":
      return "Runs on the configured Quartz schedule in the selected time zone after activation.";
    case "HTTP_REQUEST":
      return "Returns the HTTP status and response body. Test with a mock keyed by this step’s ID.";
    case "VALIDATION":
      return "Stops this path if the comparison fails. Valid input passes through unchanged.";
    case "SWITCH":
      return "Selects the matching route. Other values follow the default path.";
    case "IF":
      return "Evaluates the condition and sends input down the true or false path.";
    case "SMTP_EMAIL":
      return "Sends the configured message. Simulation uses a mock and sends no mail.";
    case "LOG":
      return "Records the incoming data in execution history.";
    case "MERGE":
      return "Waits for upstream branches and combines the active results.";
    default:
      return "Review the configuration and test this step with sample input.";
  }
}
export function caption(n: Step) {
  const c = n.config;
  if (n.type === "LIST_ITEM") return "List + index → item";
  if (n.type === "TEXT_FORMATTER" && n.id === "outgoing") return "Trim message";
  if (n.type === "TEXT_FORMATTER" && n.id === "display")
    return "Formatted text";
  if (n.type === "JSON_MAPPER" && n.id === "results") {
    const names = Object.keys(c.fields ?? {});
    return names.length === 1 ? label(names[0]) : names.length + " outputs";
  }
  switch (n.type) {
    case "TEXT_SPLIT":
      return c.separator === ","
        ? "Comma → items"
        : "Split on " + JSON.stringify(c.separator);
    case "TEXT_JOIN":
      return "Join with " + JSON.stringify(c.separator);
    case "TEXT_REPLACE":
      return c.find + " → " + (c.replacement || "remove");
    case "COUNT_ITEMS":
      return "Items → count";
    case "BASE64_ENCODE":
      return "UTF-8 → Base64";
    case "ROUND_NUMBER":
      return c.places + " decimal places";
    case "DATE_FORMATTER":
      return c.pattern;
    case "DELAY":
      return c.seconds + " seconds";
    case "MANUAL_TRIGGER":
      return "Start on demand";
    case "WEBHOOK_TRIGGER":
      return "Signed event";
    case "SCHEDULED_TRIGGER":
      return c.cron + " · " + c.zone;
    case "HTTP_REQUEST":
      return (
        c.method +
        " " +
        String(c.url)
          .split("?")[0]
          .replace(/^https?:\/\//, "")
      );
    case "JSON_MAPPER":
      return Object.keys(c.fields || {}).join(", ");
    case "IF":
    case "VALIDATION":
    case "FILTER":
    case "ARRAY_FILTER":
      return [
        String(c.key || c.left).replace(/^\{\{trigger\./, ""),
        ({ gt: ">", gte: "≥", lt: "<", lte: "≤", eq: "=", ne: "≠" } as Row)[
          c.operator
        ] || c.operator,
        c.right,
      ]
        .join(" ")
        .replace(/[{}]/g, "");
    case "SWITCH":
      return String(c.value).replace(/[{}]/g, "");
    case "SMTP_EMAIL":
      return String(c.subject);
    case "SLACK_WEBHOOK":
    case "DISCORD_WEBHOOK":
      return c.text === "Workflow update: {{input}}"
        ? "Send update"
        : String(c.text);
    case "LOG":
      return "Record input";
    case "MERGE":
      return label(String(c.join || "ALL_ACTIVE"));
    case "REMOVE_DUPLICATES":
      return "Unique items";
    default:
      return String(c.text || c.name || c.column || n.id).slice(0, 80);
  }
}
function Block({ data, selected }: NodeProps<Node<Row>>) {
  const n = data as Step,
    t = n.type,
    ports =
      t === "IF"
        ? ["true", "false"]
        : t === "SWITCH"
          ? [
              ...(Array.isArray(n.config.cases) ? n.config.cases : []),
              "default",
            ]
          : ["success"];
  if (!t.endsWith("_TRIGGER") && t !== "STOP" && !data.previewOnly)
    ports.push("error");
  return (
    <div
      className={"block " + (selected ? "chosen " : "") + (data.state || "")}
      data-stage={phase(t)}
    >
      {!t.endsWith("_TRIGGER") && (
        <Handle type="target" position={Position.Left} />
      )}
      <Glyph type={t} />
      <strong>{title(n)}</strong>
      <small title={caption(n)}>{caption(n)}</small>
      {data.state && <Badge status={data.state} />}
      {t !== "STOP" &&
        ports.map((p, i) => (
          <Handle
            title={String(p)}
            key={p}
            id={String(p)}
            type="source"
            position={Position.Right}
            style={{
              top: (100 * (i + 1)) / (ports.length + 1) + "%",
              background: p === "error" ? "#e67662" : "#589bf9",
            }}
          />
        ))}
    </div>
  );
}
function Wire(props: EdgeProps) {
  let [path, x, y] = getSmoothStepPath({ ...props, borderRadius: 10 });
  // Route long dependencies around intervening cards, including the animated packet.
  if (
    typeof props.data?.via === "number" &&
    props.targetX - props.sourceX > 160
  ) {
    const a = props.sourceX + 54,
      b = props.targetX - 54;
    y = props.data.via;
    x = (a + b) / 2;
    path =
      "M" +
      props.sourceX +
      " " +
      props.sourceY +
      " H" +
      a +
      " V" +
      y +
      " H" +
      b +
      " V" +
      props.targetY +
      " H" +
      props.targetX;
  }
  const color = props.selected
    ? "#ea9c32"
    : props.data?.muted
      ? "#8596ac66"
      : props.data?.taken
        ? "#16b89a"
        : "#5199f8";
  return (
    <>
      <BaseEdge
        id={props.id}
        path={path}
        style={{ stroke: color, strokeWidth: 2 }}
        markerEnd={props.markerEnd}
      />
      {props.animated && (
        <circle className="packet" r="4.5" fill="white" pointerEvents="none">
          <animateMotion dur="1.8s" repeatCount="indefinite" path={path} />
        </circle>
      )}
      {props.label && (
        <text
          x={x}
          y={y - 11}
          textAnchor="middle"
          className="wireLabel"
          style={{ fill: color }}
        >
          {String(props.label)}
        </text>
      )}
    </>
  );
}
export const nodeTypes = { block: Block },
  edgeTypes = { wire: Wire };
export function wires(
  g: Graph,
  steps?: Row[],
  preview = false,
  replay = false,
) {
  const states = new Map(steps?.map((s) => [s.node, s]));
  const types = new Map(g.nodes.map((n) => [n.id, n.type]));
  const outgoing = Map.groupBy(g.edges, (e) => e.source);
  const points = new Map(g.nodes.map((n) => [n.id, n.position]));
  return g.edges.map((e) => {
    const s = states.get(e.source),
      d = states.get(e.target),
      route = e.sourceHandle || "success";
    const taken =
      !!s &&
      (s.status === "SUCCEEDED"
        ? s.route === route
        : s.status === "FAILED" && route === "error");
    const muted = !!steps && !taken;
    const name =
      (
        {
          HTTP_REQUEST: "response",
          WEBHOOK_TRIGGER: "event",
          SCHEDULED_TRIGGER: "tick",
          MANUAL_TRIGGER: "start",
          MERGE: "merged",
          VALIDATION: "valid",
          FILTER: "match",
          ARRAY_FILTER: "items",
          JSON_MAPPER: "fields",
          TEXT_SPLIT: "items",
          TEXT_JOIN: "text",
          TEXT_REPLACE: "text",
          REMOVE_DUPLICATES: "items",
          COUNT_ITEMS: "count",
          LIST_ITEM: "item",
          TEXT_FORMATTER: "text",
          SMTP_EMAIL: "receipt",
          SLACK_WEBHOOK: "receipt",
          DISCORD_WEBHOOK: "receipt",
          ROUND_NUMBER: "number",
          DATE_FORMATTER: "date",
          BASE64_ENCODE: "encoded",
        } as Row
      )[types.get(e.source) || ""] || "data";
    const start = points.get(e.source),
      end = points.get(e.target);
    let via: number | undefined;
    if (start && end && end.x - start.x > 500) {
      const between = g.nodes.filter(
        (n) => n.position.x > start.x + 220 && n.position.x < end.x - 220,
      );
      if (between.length) {
        const above = Math.min(...between.map((n) => n.position.y)) - 90;
        const below = Math.max(...between.map((n) => n.position.y)) + 174;
        const sourceY = start.y + 59;
        via =
          sourceY <= above || sourceY >= below
            ? sourceY
            : sourceY - above < below - sourceY
              ? above
              : below;
      }
    }
    return {
      ...e,
      type: "wire",
      label:
        route === "success"
          ? outgoing.get(e.source)!.length > 1
            ? ""
            : name
          : route,
      data: { taken, muted, via },
      animated:
        preview ||
        (replay && taken && !!d?.started) ||
        !!(taken && ["READY", "RUNNING", "RETRY_WAIT"].includes(d?.status)),
      markerEnd: {
        type: MarkerType.ArrowClosed,
        width: 16,
        height: 16,
        color: muted ? "#8596ac66" : taken ? "#16b89a" : "#5199f8",
      },
    };
  });
}
export function Lanes({ graph: g }: { graph: Graph }) {
  const cols = Object.entries(
    Object.groupBy(g.nodes, (n) => n.position.x),
  ).sort(([a], [b]) => Number(a) - Number(b));
  if (
    cols.length < 2 ||
    cols.some(([x], i) => i && +x - Number(cols[i - 1][0]) < 248)
  )
    return null;
  return (
    <ViewportPortal>
      {cols.map(([x, col]) => {
        const ys = col!.map((n) => n.position.y),
          top = Math.min(...ys) - 62;
        const stages = new Set(
          col!.map((n) =>
            n.type === "VALIDATION" && title(n).startsWith("Check ")
              ? title(n).slice(6) === "email"
                ? "Customer"
                : "Amount"
              : n.id === "results" && n.type === "JSON_MAPPER"
                ? "Output"
                : phase(n.type),
          ),
        );
        return (
          <div
            key={x}
            className="lane"
            style={{ left: +x - 18, top, height: Math.max(...ys) - top + 143 }}
          >
            {stages.size === 1 ? [...stages][0] : "Actions"}
          </div>
        );
      })}
    </ViewportPortal>
  );
}
export function Diagram({
  revise,
  busy = false,
  graph: g,
  modelSample,
  warning,
  local,
  accept,
  back,
  suggestions,
  extend,
}: {
  revise?: import("react").ReactNode;
  busy?: boolean;
  suggestions: string[];
  modelSample?: Row;
  extend: (action: string) => void;
  graph: Graph;
  warning: string;
  local: boolean;
  accept: () => void;
  back?: () => void;
}) {
  const [index, pick] = useState(0);
  const n = g.nodes[index];
  const hook = g.nodes.some((n) => n.type === "WEBHOOK_TRIGGER");
  return (
    <div className="blueprint">
      <div className="mapPane">
        <div className="mapTitle">
          <small>
            {modelSample
              ? "QWEN3 · LOCAL AI"
              : local
                ? "LOCAL DRAFT"
                : "WORKFLOW PREVIEW"}{" "}
            · {g.nodes.length} STEPS
          </small>
          <h2>{g.name}</h2>
          <p>
            {warning.startsWith("Partial") ||
            warning.startsWith("Local adaptation")
              ? warning.split(". ")[0] + "."
              : summaries[g.name] ||
                "Select a step to inspect its configuration and outgoing routes."}
          </p>
        </div>
        <div className="mapBoard">
          <ReactFlow
            nodes={g.nodes.map((v, i) => ({
              id: v.id,
              data: {
                ...v,
                previewOnly: !g.edges.some(
                  (e) => e.source === v.id && e.sourceHandle === "error",
                ),
              },
              position: v.position,
              type: "block",
              selected: i === index,
            }))}
            nodeTypes={nodeTypes}
            edges={wires(g, undefined, true)}
            edgeTypes={edgeTypes}
            nodesDraggable={false}
            nodesConnectable={false}
            deleteKeyCode={null}
            minZoom={0.08}
            fitView
            fitViewOptions={{ maxZoom: 1.08, padding: 0.12 }}
            onNodeClick={(_, v) =>
              pick(g.nodes.findIndex((x) => x.id === v.id))
            }
          >
            <Background color="#36445b" gap={22} />
            <Lanes graph={g} />
            <Controls showInteractive={false} />
          </ReactFlow>
          <small className="legend">Animated paths · Preview only</small>
        </div>
      </div>
      <div className="guide">
        <div className="guideBody">
          {revise}
          <h3>Workflow steps</h3>
          {g.nodes.map((v, i) => (
            <button
              className={index === i ? "picked" : ""}
              key={v.id}
              onClick={() => pick(i)}
            >
              <Glyph type={v.type} />
              <span>
                {i + 1}. {title(v)}
                <small>{caption(v)}</small>
              </span>
            </button>
          ))}
          <h4>Step details · {n.id}</h4>
          <p>{guide(n)}</p>
          {Object.keys(n.config).length > 0 && <pre>{pretty(n.config)}</pre>}
          {g.edges
            .filter((e) => e.source === n.id)
            .map((e) => (
              <div key={e.id}>
                {e.sourceHandle || "success"} →{" "}
                {title(g.nodes.find((v) => v.id === e.target)!)}
              </div>
            ))}
          {back && suggestions.length > 0 && (
            <>
              <h4>Related actions</h4>
              <p>From similar patterns. Choose one to edit your prompt.</p>
              <div className="actions">
                {suggestions.map((a) => (
                  <button key={a} onClick={() => extend(a)}>
                    + {a}
                  </button>
                ))}
              </div>
            </>
          )}
          <h4>Before publishing</h4>
          {g.nodes.some(
            (n) => n.config.url === "http://mock:8080/tickets/cancel",
          ) && (
            <p>
              Test uses a mock response. Set confirm to false to skip
              cancellation, or set the mock status to NOT_ELIGIBLE to try
              review. Run uses the local service. Only DEMO-1001 is eligible.
            </p>
          )}
          {local && (
            <p>
              Drafts stay inactive until you approve, publish and activate them.
            </p>
          )}
          {hook && (
            <p>
              Assign a webhook-trigger credential to verify incoming events.
            </p>
          )}
          <p>
            {warning ||
              "Review destinations and run a simulation from Test before activating."}
          </p>
          <details>
            <summary>Example test data</summary>
            <pre>{pretty(example(g, modelSample))}</pre>
          </details>
          <details>
            <summary>Definition</summary>
            <pre>{pretty(g)}</pre>
          </details>
        </div>
        <div className="guideFoot">
          {back && (
            <button disabled={busy} onClick={back}>
              Edit prompt
            </button>
          )}
          <button className="primary" disabled={busy} onClick={accept}>
            Use draft
          </button>
        </div>
      </div>
    </div>
  );
}
