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
  const ops = ["RUNNING", "WAITING", "QUEUED"].includes(r.status)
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
