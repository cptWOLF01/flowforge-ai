import { useEffect, useState, useRef, type ReactNode } from "react";
import { Link, useParams } from "react-router-dom";
import {
  ReactFlow,
  ReactFlowProvider,
  MiniMap,
  Background,
  Controls,
  Handle,
  Position,
  applyNodeChanges,
  addEdge,
  useReactFlow,
  type NodeProps,
  type Node,
} from "@xyflow/react";
import {
  ArrowLeft,
  Play,
  FlaskConical,
  Upload,
  Search,
  Undo2,
  Redo2,
  Network,
  Download,
  Settings2,
  History,
  Check,
  Copy,
  Trash2,
  PanelBottom,
  ChevronRight,
  GripVertical,
} from "lucide-react";
import {
  act,
  api,
  notify,
  label,
  useData,
  post,
  pretty,
  refresh,
  type Row,
  type Graph,
} from "../api";
import { Badge, Glyph, Modal, JsonField } from "../components/ui";
import { useEditor, upstream, arrange } from "../stores/editor";
import { useRun, Inspect } from "./Run";

function Block({ data, selected }: NodeProps<Node<Row>>) {
  const t = data.type,
    ports =
      t === "IF"
        ? ["true", "false"]
        : t === "SWITCH"
          ? [
              ...(Array.isArray(data.config.cases) ? data.config.cases : []),
              "default",
            ]
          : ["success"];
  if (!t.endsWith("_TRIGGER") && t !== "STOP") ports.push("error");
  return (
    <div
      className={"block " + (selected ? "chosen " : "") + (data.state || "")}
    >
      {!t.endsWith("_TRIGGER") && (
        <Handle type="target" position={Position.Left} />
      )}
      <Glyph type={t} />
      <div>
        <strong>{label(t)}</strong>
        <code>{data.id}</code>
      </div>
      {data.state && <Badge status={data.state} />}
      {t !== "STOP" &&
        ports.map((p: string, i: number) => (
          <Handle
            title={String(p)}
            key={p}
            id={String(p)}
            type="source"
            position={Position.Right}
            style={{
              top: (100 * (i + 1)) / (ports.length + 1) + "%",
              background: p === "error" ? "#e67662" : "#0eab94",
            }}
          />
        ))}
    </div>
  );
}
const nodeTypes = { block: Block };
const uid = () => "n" + crypto.randomUUID().slice(0, 7);
export function Editor({ theme }: { theme: ReactNode }) {
  const { id } = useParams();
  const { data, error } = useData<Row>("workflows/" + id);
  if (!data)
    return (
      <p>
        {error?.message || "Loading editor…"} <Link to="/workflows">Back</Link>
      </p>
    );
  return (
    <ReactFlowProvider>
      <Studio key={id} initial={data} theme={theme} />
    </ReactFlowProvider>
  );
}
function Studio({ initial, theme }: { initial: Row; theme: ReactNode }) {
  const base = "workflows/" + initial.id;
  const { data: catalog = {} } = useData<Row>("nodes");
  const { graph: g, edit, reset, undo, redo, past, future } = useEditor();
  const saved = useRef<Graph>(initial.draft),
    revision = useRef(initial.revision),
    saving = useRef<Promise<void> | null>(null);
  const [ready, start] = useState(false),
    [saveStatus, status] = useState("Saved"),
    [selected, select] = useState<string[]>([]),
    [search, filter] = useState(""),
    [modal, open] = useState(""),
    [run, track] = useState(""),
    [bottom, expand] = useState(false),
    [sample, input] = useState<Row>({
      trigger: { value: true, email: "demo@example.org", action: "opened" },
      mocks: {},
    }),
    [version, publish] = useState(initial.published),
    [active, activate] = useState(initial.status === "ACTIVE");
  const flow = useReactFlow();
  const { data: r } = useRun(run);
  const clipboard = useRef<Graph | undefined>(undefined);
  const node = g.nodes.find((n) => n.id === selected[0]);
  const step = r?.nodes.find((x: Row) => x.node === node?.id);
  useEffect(() => {
    reset(initial.draft);
    start(true);
  }, []);
  async function flush(): Promise<void> {
    while (saving.current) await saving.current;
    const graph = useEditor.getState().graph;
    if (graph === saved.current) return;
    status("Saving…");
    saving.current = api(base, "PATCH", {
      revision: revision.current,
      draft: graph,
    })
      .then((res) => {
        revision.current = res.revision;
        saved.current = graph;
        status("Saved");
      })
      .catch((e) => {
        status("Save conflict");
        throw e;
      })
      .finally(() => (saving.current = null));
    await saving.current;
  }
  useEffect(() => {
    if (!ready || g === saved.current) return;
    status("Unsaved");
    const timer = setTimeout(() => act(flush), 700);
    const before = (e: BeforeUnloadEvent) => {
      if (saved.current !== g) e.preventDefault();
    };
    window.addEventListener("beforeunload", before);
    return () => {
      clearTimeout(timer);
      window.removeEventListener("beforeunload", before);
    };
  }, [g, ready]);
  function copy() {
    clipboard.current = {
      ...g,
      nodes: g.nodes.filter((n) => selected.includes(n.id)),
      edges: g.edges.filter(
        (e) => selected.includes(e.source) && selected.includes(e.target),
      ),
    };
  }
  function paste() {
    const clip = clipboard.current;
    if (!clip?.nodes.length) return;
    const ids = Object.fromEntries(clip.nodes.map((n) => [n.id, uid()]));
    edit({
      ...g,
      nodes: [
        ...g.nodes,
        ...clip.nodes.map((n) => ({
          ...n,
          id: ids[n.id],
          position: { x: n.position.x + 50, y: n.position.y + 110 },
        })),
      ],
      edges: [
        ...g.edges,
        ...clip.edges.map((e) => ({
          ...e,
          id: uid(),
          source: ids[e.source],
          target: ids[e.target],
        })),
      ],
    });
    select(Object.values(ids));
  }
  useEffect(() => {
    function key(e: KeyboardEvent) {
      if (
        !(e.ctrlKey || e.metaKey) ||
        (e.target as Element).closest("input,textarea,select")
      )
        return;
      const fn: Row = {
        z: e.shiftKey ? redo : undo,
        y: redo,
        c: copy,
        v: paste,
        d: () => {
          copy();
          paste();
        },
        s: () => act(flush),
      };
      if (fn[e.key.toLowerCase()]) {
        e.preventDefault();
        fn[e.key.toLowerCase()]();
      }
    }
    window.addEventListener("keydown", key);
    return () => window.removeEventListener("keydown", key);
  });
  useEffect(() => {
    if (ready) {
      const timer = setTimeout(
        () => flow.fitView({ maxZoom: 1, duration: 200, padding: 0.12 }),
        100,
      );
      return () => clearTimeout(timer);
    }
  }, [!!node, ready]);
  const [edgeSelection, setEdgeSelection] = useState<string[]>([]);
  if (!ready) return null;
  function add(
    type: string,
    position = { x: 100 + g.nodes.length * 250, y: 160 },
  ) {
    const config = structuredClone(catalog[type].defaults);
    if (type.endsWith("_TRIGGER")) {
      const existing = g.nodes.find((n) => n.type.endsWith("_TRIGGER"));
      if (existing) {
        if (
          existing.type !== type &&
          confirm("Replace current trigger configuration?")
        ) {
          edit({
            ...g,
            nodes: g.nodes.map((n) =>
              n === existing ? { ...n, type, config } : n,
            ),
          });
          select([existing.id]);
        }
        return;
      }
    }
    const id = uid();
    edit({ ...g, nodes: [...g.nodes, { id, type, config, position }] });
    select([id]);
    setTimeout(() => flow.fitView({ duration: 250, maxZoom: 1 }), 75);
  }
  function remove(ids: string[]) {
    const graph = useEditor.getState().graph;
    edit({
      ...graph,
      nodes: graph.nodes.filter((n) => !ids.includes(n.id)),
      edges: graph.edges.filter(
        (e) => !ids.includes(e.source) && !ids.includes(e.target),
      ),
    });
    select([]);
  }
  const groups = Object.groupBy(
    Object.keys(catalog).filter((t) =>
      label(t).toLowerCase().includes(search.toLowerCase()),
    ),
    (t) => catalog[t].group,
  );
  const nodes = g.nodes.map((n) => ({
    initialWidth: 196,
    initialHeight: 65,
    id: n.id,
    type: "block",
    position: n.position,
    selected: selected.includes(n.id),
    data: { ...n, state: r?.nodes.find((x: Row) => x.node === n.id)?.status },
  }));

  const edges = g.edges.map((e) => ({
    ...e,
    selected: edgeSelection.includes(e.id),
    label: e.sourceHandle !== "success" ? e.sourceHandle : undefined,
    animated: r?.nodes.some(
      (x: Row) => x.node === e.target && x.status === "RUNNING",
    ),
  }));
  const execute = (op: string) =>
    act(async () => {
      await flush();
      if (document.querySelector("textarea.invalid"))
        throw Error("Correct invalid JSON before executing");
      const res = await post(base + "/" + op, sample);
      track(res.id);
      expand(true);
      open("");
    });
  const close = () => open("");
  return (
    <div className="studio">
      <header className="top">
        <a
          title="Back to workflows"
          href="/workflows"
          onClick={(e) => {
            e.preventDefault();
            act(async () => {
              await flush();
              location.assign("/workflows");
            });
          }}
        >
          <ArrowLeft />
        </a>
        <input
          aria-label="Workflow name"
          value={g.name}
          onChange={(e) => edit({ ...g, name: e.target.value })}
        />
        <small>{saveStatus}</small>
        <button onClick={() => open("Versions")}>
          <History />
          {version ? "v" + version : "Draft"}
        </button>
        <div className="actions">
          {theme}
          <button title="Settings" onClick={() => open("Settings")}>
            <Settings2 />
          </button>
          <button onClick={() => open("Simulate")}>
            <FlaskConical />
            Test
          </button>
          <button
            disabled={!version}
            onClick={() => open("Run published version")}
          >
            <Play />
            Run
          </button>
          <button
            className="primary"
            onClick={() =>
              act(async () => {
                const desc = prompt("Version description", "Published");
                if (desc === null) return;
                await flush();
                publish(
                  await post(
                    base + "/publish?description=" + encodeURIComponent(desc),
                  ),
                );
                activate(false);
                notify("Version published · inactive");
              })
            }
          >
            <Upload />
            Publish
          </button>
          <button
            disabled={!version}
            onClick={() =>
              act(async () => {
                await post(base + (active ? "/deactivate" : "/activate"));
                activate(!active);
              })
            }
          >
            {active ? "Deactivate" : "Activate"}
          </button>
        </div>
      </header>
      <div className="studioBody">
        <aside>
          <h3>Node library</h3>
          <div className="search">
            <Search size={16} />
            <input
              placeholder="Search nodes"
              value={search}
              onChange={(e) => filter(e.target.value)}
            />
          </div>
          {Object.entries(groups).map(([group, types]) => (
            <div key={group}>
              <h4>{group}</h4>
              {types?.map((t) => (
                <button
                  key={t}
                  draggable
                  onDragStart={(e) => e.dataTransfer.setData("forge", t)}
                  onClick={() => add(t)}
                >
                  <Glyph type={t} />
                  {label(t)}
                  <GripVertical />
                </button>
              ))}
            </div>
          ))}
        </aside>
        <div
          className="canvas"
          onDragOver={(e) => e.preventDefault()}
          onDrop={(e) => {
            e.preventDefault();
            const type = e.dataTransfer.getData("forge");
            if (catalog[type])
              add(
                type,
                flow.screenToFlowPosition({ x: e.clientX, y: e.clientY }),
              );
          }}
        >
          <ReactFlow
            nodeTypes={nodeTypes}
            nodes={nodes}
            edges={edges}
            fitView
            fitViewOptions={{ maxZoom: 1 }}
            snapToGrid
            snapGrid={[10, 10]}
            minZoom={0.15}
            deleteKeyCode={["Backspace", "Delete"]}
            onNodesChange={(changes) => {
              const next = applyNodeChanges(changes, nodes);
              if (changes.some((c) => c.type === "select"))
                select(next.filter((n) => n.selected).map((n) => n.id));
              if (changes.some((c) => c.type === "position"))
                edit(
                  {
                    ...g,
                    nodes: next.map((n) => ({
                      id: n.id,
                      type: n.data.type,
                      config: n.data.config,
                      position: n.position,
                    })),
                  },
                  false,
                );
              const deleted = changes.flatMap((c) =>
                c.type === "remove" ? [c.id] : [],
              );
              if (deleted.length) remove(deleted);
            }}
            onNodeDragStart={() => edit({ ...g })}
            onEdgesChange={(changes) =>
              setEdgeSelection((ids) => {
                const set = new Set(ids);
                for (const c of changes)
                  if (c.type === "select") {
                    if (c.selected) set.add(c.id);
                    else set.delete(c.id);
                  }
                return [...set];
              })
            }
            onEdgesDelete={(es) => {
              const graph = useEditor.getState().graph;
              edit({
                ...graph,
                edges: graph.edges.filter(
                  (e) => !es.some((x) => x.id === e.id),
                ),
              });
            }}
            onConnect={(c) => edit({ ...g, edges: addEdge(c, g.edges) })}
            isValidConnection={(c) =>
              c.source !== c.target && !upstream(g, c.source).has(c.target)
            }
            onPaneClick={() => select([])}
          >
            <Background gap={20} size={1.25} color="var(--dot)" />
            <Controls />
            <MiniMap pannable zoomable nodeColor="#24aa9c" />
          </ReactFlow>
          <div className="tools">
            <button title="Undo" disabled={!past.length} onClick={undo}>
              <Undo2 />
            </button>
            <button title="Redo" disabled={!future.length} onClick={redo}>
              <Redo2 />
            </button>
            <button
              title="Auto layout"
              onClick={() => {
                edit(arrange(g));
                setTimeout(() => flow.fitView(), 100);
              }}
            >
              <Network />
            </button>
            <button
              onClick={() =>
                act(async () => {
                  await flush();
                  await post(base + "/validate");
                  notify("Workflow valid");
                })
              }
            >
              <Check />
              Validate
            </button>
          </div>
          {r && (
            <div className="runflag">
              {r.simulation ? "Simulation" : "Live"} <Badge status={r.status} />
            </div>
          )}
        </div>
        {node && catalog[node.type] && (
          <section className="inspector">
            <header>
              <Glyph type={node.type} />
              <h3>{label(node.type)}</h3>
              <button
                title="Duplicate"
                onClick={() => {
                  copy();
                  paste();
                }}
              >
                <Copy />
              </button>
              <button title="Remove node" onClick={() => remove(selected)}>
                <Trash2 />
              </button>
            </header>
            <code>{node.id}</code>
            <Config
              key={node.id}
              node={node}
              def={catalog[node.type]}
              change={(config) =>
                edit({
                  ...g,
                  nodes: g.nodes.map((n) =>
                    n === node ? { ...n, config } : n,
                  ),
                })
              }
              run={r}
            />
            <button onClick={() => open("Test node")}>
              <FlaskConical />
              Test node
            </button>
            {step && <Inspect node={step} />}
          </section>
        )}
      </div>
      <div className="timeline">
        <header>
          <button onClick={() => expand(!bottom)}>
            <PanelBottom /> Execution timeline
          </button>
          {r && (
            <Link
              onClick={(e) => {
                if (g !== saved.current) {
                  e.preventDefault();
                  act(async () => {
                    await flush();
                    location.assign("/executions/" + run);
                  });
                }
              }}
              to={"/executions/" + run}
            >
              Inspect run →
            </Link>
          )}
        </header>
        {bottom && (
          <div>
            {!r
              ? "Test or run to inspect steps."
              : r.nodes.map((n: Row) => (
                  <button key={n.node} onClick={() => select([n.node])}>
                    {n.node}
                    <Badge status={n.status} />
                  </button>
                ))}
          </div>
        )}
      </div>
      {modal && (
        <Modal title={modal} close={close}>
          {modal === "Settings" ? (
            <div className="actions">
              <a
                download={g.name + ".json"}
                href={
                  "data:application/json;charset=utf-8," +
                  encodeURIComponent(pretty(g))
                }
              >
                <Download />
                Export
              </a>
              <button
                onClick={() =>
                  act(async () => {
                    await post("templates", g);
                    notify("Template saved");
                    close();
                  })
                }
              >
                Save as template
              </button>
              <button onClick={() => act(flush)}>Save now</button>
            </div>
          ) : modal === "Versions" ? (
            <Versions base={base} flush={flush} />
          ) : (
            <>
              <p>
                {modal === "Run published version"
                  ? "Live actions will use v" + version + "."
                  : "Simulation only. Add mock outputs by node ID for each external step."}
              </p>
              <JsonField value={sample} change={input} />
              {modal === "Test node" ? (
                <TestNode node={node!} sample={sample} />
              ) : (
                <button
                  className="primary"
                  onClick={() =>
                    execute(modal === "Simulate" ? "simulate" : "execute")
                  }
                >
                  Start {modal === "Simulate" ? "simulation" : "run"}
                </button>
              )}
            </>
          )}
        </Modal>
      )}
    </div>
  );
}
function Versions({
  base,
  flush,
}: {
  base: string;
  flush: () => Promise<void>;
}) {
  const { data } = useData(base + "/versions");
  const [old, set] = useState<Graph>();
  const current = useEditor((s) => s.graph);
  return (
    <>
      {!data?.length && <p>No published versions yet.</p>}
      {data?.map((v) => (
        <div className="line" key={v.version}>
          v{v.version} {v.description}
          <button
            onClick={() =>
              act(async () => set(await api(base + "/versions/" + v.version)))
            }
          >
            Compare
          </button>
          <button
            onClick={() =>
              act(async () => {
                if (
                  !confirm("Replace draft and publish a new inactive version?")
                )
                  return;
                await flush();
                await post(base + "/versions/" + v.version + "/restore");
                location.reload();
              })
            }
          >
            Restore
          </button>
        </div>
      ))}
      {old && (
        <div className="split">
          <div>
            Historical<pre>{pretty(old)}</pre>
          </div>
          <div>
            Draft<pre>{pretty(current)}</pre>
          </div>
        </div>
      )}
    </>
  );
}
function TestNode({
  node,
  sample,
}: {
  node: Graph["nodes"][number];
  sample: Row;
}) {
  const [result, set] = useState<Row>();
  return (
    <>
      <button
        onClick={() =>
          act(async () => set(await post("nodes/test", { node, sample })))
        }
      >
        Simulate step
      </button>
      <pre>{pretty(result)}</pre>
    </>
  );
}
function fieldsOf(value: unknown, prefix = "", depth = 0): string[] {
  if (!value || typeof value !== "object" || depth > 3) return [];
  return Object.entries(value)
    .slice(0, 10)
    .flatMap(([k, v]) => {
      const path = prefix + (Array.isArray(value) ? "[" + k + "]" : "." + k);
      return [path, ...fieldsOf(v, path, depth + 1)];
    })
    .slice(0, 35);
}
function Config({
  node,
  def,
  change,
  run,
}: {
  node: Graph["nodes"][number];
  def: Row;
  change: (c: Row) => void;
  run?: Row;
}) {
  const { data } = useData("credentials");
  const [field, focus] = useState("");
  const [raw, toggle] = useState(false);
  const g = useEditor((s) => s.graph);
  const c = node.config;
  const set = (k: string, v: unknown) => change({ ...c, [k]: v });
  const options: Row = {
    method: ["GET", "POST", "PUT", "PATCH", "DELETE"],
    operator: ["eq", "ne", "lt", "gt", "lte", "gte", "contains", "exists"],
    join: ["ALL_ACTIVE", "ANY_SUCCESS"],
    misfire: ["SKIP", "FIRE_ONCE"],
  };
  return (
    <>
      <h4>Configuration</h4>
      {node.type === "SCHEDULED_TRIGGER" && (
        <label>
          Repeat
          <select
            value={
              [
                "0 0/5 * * * ?",
                "0 0 * * * ?",
                "0 0 9 * * ?",
                "0 0 9 ? * MON",
              ].includes(c.cron)
                ? c.cron
                : ""
            }
            onChange={(e) => set("cron", e.target.value)}
          >
            <option value="">Custom cron</option>
            <option value="0 0/5 * * * ?">Every 5 minutes</option>
            <option value="0 0 * * * ?">Hourly</option>
            <option value="0 0 9 * * ?">Every day at 9 am</option>
            <option value="0 0 9 ? * MON">Monday at 9 am</option>
          </select>
        </label>
      )}
      {node.type === "HTTP_REQUEST" && c.method !== "GET" && !("body" in c) && (
        <button onClick={() => set("body", {})}>Add JSON body</button>
      )}
      {def.external && !def.unsafe && (
        <label>
          Maximum attempts
          <input
            type="number"
            min={1}
            max={5}
            value={c.maxAttempts ?? 3}
            onChange={(e) => set("maxAttempts", Number(e.target.value))}
          />
        </label>
      )}
      {Object.entries({ ...def.defaults, ...c })
        .filter(([k]) => k !== "credentialId" && k !== "maxAttempts")
        .map(([k, v]) => (
          <label key={k}>
            {k}
            {options[k] ? (
              <select
                value={String(v)}
                onChange={(e) => set(k, e.target.value)}
              >
                {options[k].map((x: string) => (
                  <option key={x}>{x}</option>
                ))}
              </select>
            ) : typeof v === "object" || typeof v === "boolean" ? (
              <JsonField value={v} change={(val) => set(k, val)} />
            ) : (
              <input
                value={String(v)}
                onFocus={() => focus(k)}
                onChange={(e) =>
                  set(
                    k,
                    typeof v === "number"
                      ? Number(e.target.value)
                      : e.target.value,
                  )
                }
              />
            )}
          </label>
        ))}
      {(def.external || node.type === "WEBHOOK_TRIGGER") && (
        <label>
          Credential
          <select
            value={c.credentialId || ""}
            onChange={(e) => set("credentialId", e.target.value || undefined)}
          >
            <option value="">None</option>
            {data?.map((d) => (
              <option key={d.id} value={d.id}>
                {d.name} · {d.destination}
              </option>
            ))}
          </select>
        </label>
      )}
      {field && (
        <>
          <h4>Insert into {field}</h4>
          {[...upstream(g, node.id)].map((id) => (
            <div key={id}>
              {[
                "",
                ...fieldsOf(run?.nodes.find((n: Row) => n.node === id)?.output),
              ].map((s) => (
                <button
                  key={s}
                  onClick={() => set(field, "{{" + id + s + "}}")}
                >
                  {id + s}
                </button>
              ))}
            </div>
          ))}
        </>
      )}
      <details open={raw} onToggle={(e) => toggle(e.currentTarget.open)}>
        <summary>Advanced JSON</summary>
        {raw && <JsonField value={c} change={change} />}
      </details>
    </>
  );
}
