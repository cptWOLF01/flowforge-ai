import { useEffect, useState } from "react";
import { useNavigate } from "react-router-dom";
import { act, post, pretty, time, useData, label, type Row } from "../api";
import { Badge } from "../components/ui";
export function useRun(id: string) {
  const query = useData<Row>(id ? "executions/" + id : "");
  const done = ["FAILED", "CANCELLED", "SUCCEEDED"].includes(
    query.data?.status,
  );
  useEffect(() => {
    if (!id || done) return;
    const source = new EventSource("/api/v1/executions/" + id + "/events");
    const sync = () => void query.refetch();
    source.onmessage = sync;
    source.addEventListener("snapshot", sync);
    const timer = setInterval(sync, 5000);
    return () => {
      source.close();
      clearInterval(timer);
    };
  }, [id, done]);
  return query;
}
export function Inspect({ node }: { node: Row }) {
  return (
    <div>
      <header>
        <code>{node.node}</code>
        <Badge status={node.status} />
      </header>
      <p>
        {node.started && time(node.started)} · {node.attempts} attempts{" "}
        {node.finished &&
          node.started &&
          " · " +
            (Date.parse(node.finished) - Date.parse(node.started)) +
            " ms"}
      </p>
      {node.error && <p role="alert">{node.error}</p>}
      {["input", "output"].map((k) => (
        <div key={k}>
          <h4>{k}</h4>
          <pre>{pretty(node[k])}</pre>
        </div>
      ))}
    </div>
  );
}
export function Run({ id }: { id: string }) {
  const { data: r, error, refetch } = useRun(id);
  const [selected, set] = useState("");
  const nav = useNavigate();
  if (!r) return <p>{error?.message || "Loading run…"}</p>;
  const node = r.nodes.find((n: Row) => n.node === selected) || r.nodes[0];
  const ops =
    r.status === "PAUSING"
      ? ["cancel"]
      : ["CANCEL_REQUESTED", "NEEDS_REVIEW"].includes(r.status)
        ? []
        : ["RUNNING", "WAITING", "QUEUED"].includes(r.status)
          ? ["pause", "cancel"]
          : r.status === "PAUSED"
            ? ["resume", "cancel"]
            : ["FAILED", "NEEDS_REVIEW"].includes(r.status)
              ? ["retry", "restart"]
              : ["restart"];
  return (
    <>
      <header>
        <div>
          <h1>
            {r.graph.name} <Badge status={r.status} />
          </h1>
          <p>
            {r.simulation ? "Simulation" : "Live"} · v{r.version} ·{" "}
            {time(r.created)}{" "}
            {r.finished &&
              " · " + (Date.parse(r.finished) - Date.parse(r.created)) + " ms"}
          </p>
        </div>
        <div className="actions">
          {ops.map((op) => (
            <button
              key={op}
              onClick={() =>
                act(async () => {
                  if (
                    ["retry", "restart", "cancel"].includes(op) &&
                    !confirm(
                      "External actions cannot be undone. Retrying or restarting may repeat them. Continue?",
                    )
                  )
                    return;
                  const next = await post("executions/" + id + "/" + op);
                  await refetch();
                  nav("/executions/" + next.id);
                })
              }
            >
              {label(op)}
            </button>
          ))}
        </div>
      </header>
      {r.status === "NEEDS_REVIEW" && (
        <section>
          <h2>Check the external record before continuing</h2>
          <p>
            The worker could not confirm the outcome. Leave this run on hold
            until you know whether the action took effect.
          </p>
          {r.nodes
            .filter((n: Row) => n.status === "NEEDS_REVIEW")
            .map((n: Row) => (
              <Review key={n.attempt_id} run={r} step={n} sync={refetch} />
            ))}
        </section>
      )}
      {["PAUSING", "CANCEL_REQUESTED"].includes(r.status) && (
        <p>
          Waiting for in-flight steps to finish or their leases to expire. New
          steps are blocked.
        </p>
      )}
      <div className="split">
        <section>
          <h2>Timeline</h2>
          {r.nodes.map((n: Row) => (
            <button
              className={"line " + (n === node ? "active" : "")}
              key={n.node}
              onClick={() => set(n.node)}
            >
              {n.node}
              <Badge status={n.status} />
            </button>
          ))}
        </section>
        <section>{node && <Inspect node={node} />}</section>
      </div>
      <details>
        <summary>Execution logs</summary>
        <Logs key={r.status} id={id} />
      </details>
    </>
  );
}
function Logs({ id }: { id: string }) {
  const { data } = useData("executions/" + id + "/logs");
  return <pre>{pretty(data)}</pre>;
}
function Review({
  run,
  step,
  sync,
}: {
  run: Row;
  step: Row;
  sync: () => Promise<unknown>;
}) {
  const [value, set] = useState("{}");
  const [busy, lock] = useState(false);
  function resolve(applied: boolean) {
    const action = applied
      ? "Record this result without sending the action again"
      : run.cancel_intent
        ? "Confirm the action did not occur and finish cancelling"
        : "Confirm the action did not occur and retry it";
    if (!confirm(action + "?")) return;
    lock(true);
    act(async () => {
      try {
        await post("executions/" + run.id + "/review/" + step.node, {
          attemptId: step.attempt_id,
          decision: applied ? "APPLIED" : "NOT_APPLIED",
          output: applied ? JSON.parse(value) : undefined,
        });
        await sync();
      } finally {
        lock(false);
      }
    });
  }
  return (
    <div>
      <h3>
        {step.node} · Attempt {step.attempt_id}
      </h3>
      <label>
        Confirmed output JSON
        <textarea value={value} onChange={(e) => set(e.target.value)} />
      </label>
      <div className="actions">
        <button disabled={busy} onClick={() => resolve(true)}>
          Already applied · Save result
        </button>
        <button disabled={busy} onClick={() => resolve(false)}>
          {run.cancel_intent
            ? "Not applied · Cancel"
            : "Not applied · Retry step"}
        </button>
      </div>
    </div>
  );
}
