import { Lanes, example, wires, edgeTypes, nodeTypes } from "./Diagram";
import { X } from "lucide-react";
import { useEffect, useState, useRef, type ReactNode } from "react";
import { Link, useParams, useLocation } from "react-router-dom";
import {
  ReactFlow,
  ReactFlowProvider,
  Background,
  Controls,
  applyNodeChanges,
  addEdge,
  useReactFlow,
  useStore,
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
import { OverviewMap } from "./OverviewMap";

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
  const modelSample = useLocation().state?.modelSample;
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
    [sample, input] = useState<Row>(() => example(initial.draft, modelSample)),
    [live, setLive] = useState<Row>({
      trigger: initial.draft.nodes.some(
        (n: Row) => n.config.url === "http://mock:8080/tickets/cancel",
      )
        ? { ticketId: "DEMO-1001", confirm: false }
        : initial.draft.nodes.some(
              (n: Row) => n.config.left === "{{trigger.sizeBytes}}",
            )
          ? { fileName: "report.csv", sizeBytes: 1024 }
          : initial.draft.nodes.some(
                (n: Row) => n.id === "results" && n.type === "JSON_MAPPER",
              )
            ? {
                ...sample.trigger,
                ...("confirmDelivery" in sample.trigger
                  ? { confirmDelivery: false }
                  : {}),
              }
            : { value: true, email: "demo@example.org", action: "opened" },
    }),
    [sampleKey, resetSample] = useState(0),
    [version, publish] = useState(initial.published),
    [active, activate] = useState(initial.status === "ACTIVE");
  const testing = modal === "Simulate" || modal === "Test node";
  const flow = useReactFlow();
  const width = useStore((state) => state.width);
  const height = useStore((state) => state.height);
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
      // Fit once after the inspector resizes the canvas. A tween moves ports
      // underneath a pointer that has already started connecting two nodes.
      const frame = requestAnimationFrame(() =>
        flow.fitView({ maxZoom: 1, padding: 0.12 }),
      );
      return () => cancelAnimationFrame(frame);
    }
  }, [width, height, ready]);
  const [replay, setReplay] = useState(false);
  useEffect(() => {
    setReplay(false);
  }, [run, g]);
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
    requestAnimationFrame(() => flow.fitView({ maxZoom: 1, padding: 0.12 }));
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
    initialWidth: 206,
    initialHeight: 118,
    id: n.id,
    type: "block",
    position: n.position,
    selected: selected.includes(n.id),
    data: { ...n, state: r?.nodes.find((x: Row) => x.node === n.id)?.status },
  }));

  const edges = wires(g, r?.nodes, false, replay).map((e) => ({
    ...e,
    selected: edgeSelection.includes(e.id),
  }));
  const execute = (op: string) =>
    act(async () => {
      await flush();
      if (document.querySelector("textarea.invalid"))
        throw Error("Correct invalid JSON before executing");
      const res = await post(
        base + "/" + op,
        op === "simulate" ? sample : live,
      );
      track(res.id);
      expand(op === "execute");
      if (op === "execute") open("");
    });
  const close = () => {
    setReplay(false);
    open("");
  };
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
            edgeTypes={edgeTypes}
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
            <Lanes graph={g} />
            <Background gap={20} size={1.25} color="var(--dot)" />
            <Controls position="bottom-right" />
            {!testing && <OverviewMap select={select} />}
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
              {replay ? "Replay" : r.simulation ? "Simulation" : "Live"}{" "}
              <Badge status={r.status} />
            </div>
          )}
        </div>
        {testing ? (
          <section className="inspector testBench">
            <header>
              <FlaskConical />
              <h3>{modal === "Simulate" ? "Test workflow" : "Test node"}</h3>
              <button aria-label="Close test panel" onClick={close}>
                <X />
              </button>
            </header>
            <small>Simulation only · External actions are mocked.</small>
            <div className="testBar">
              <h4>Test input</h4>
              <button
                onClick={() => {
                  input(example(g, modelSample));
                  resetSample(sampleKey + 1);
                }}
              >
                Load example
              </button>
            </div>
            <JsonField key={sampleKey} value={sample} change={input} />
            {modal === "Test node" ? (
              node ? (
                <TestNode key={node.id} node={node} sample={sample} />
              ) : (
                <p>Select a node to test.</p>
              )
            ) : (
              <>
                <button className="primary" onClick={() => execute("simulate")}>
                  Start simulation
                </button>
                {r?.simulation && (
                  <>
                    <div className="testBar">
                      <h4>Last simulation</h4>
                      {["SUCCEEDED", "FAILED"].includes(r.status) && (
                        <button
                          aria-pressed={replay}
                          onClick={() => setReplay(!replay)}
                        >
                          {replay ? "Stop replay" : "Replay flow"}
                        </button>
                      )}
                    </div>
                    <Badge status={r.status} />
                    {r.nodes.map((x: Row) => (
                      <button
                        key={x.node}
                        className={"testStep " + (x === step ? "picked" : "")}
                        onClick={() => {
                          select([x.node]);
                          requestAnimationFrame(() =>
                            document
                              .querySelector(".testBench .resultDetail")
                              ?.scrollIntoView({ block: "nearest" }),
                          );
                        }}
                      >
                        {x.node}
                        <Badge status={x.status} />
                      </button>
                    ))}
                    {step ? (
                      <div className="resultDetail">
                        <Inspect node={step} />
                      </div>
                    ) : (
                      <p>Select a step to inspect its input and output.</p>
                    )}
                  </>
                )}
              </>
            )}
          </section>
        ) : (
          node &&
          catalog[node.type] && (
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
          )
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
      {modal && !testing && (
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
              <p>Live actions will use v{version}.</p>
              <JsonField value={live} change={setLive} />
              <button className="primary" onClick={() => execute("execute")}>
                Start run
              </button>
            </>
          )}
        </Modal>
      )}
    </div>
  );
}
function changes(old: Graph, draft: Graph) {
  const lines: string[] = [];
  function compare(a: unknown, b: unknown, path: string) {
    if (a === b) return;
    if (
      a &&
      b &&
      typeof a === "object" &&
      typeof b === "object" &&
      Array.isArray(a) === Array.isArray(b)
    ) {
      for (const key of new Set([...Object.keys(a), ...Object.keys(b)]))
        compare((a as Row)[key], (b as Row)[key], path + "." + key);
    } else
      lines.push(
        (a === undefined
          ? "Added "
          : b === undefined
            ? "Removed "
            : "Changed ") + path,
      );
  }
  const byId = (rows: { id: string }[]) =>
    Object.fromEntries(rows.map((r) => [r.id, r]));
  compare(old.name, draft.name, "name");
  compare(byId(old.nodes), byId(draft.nodes), "nodes");
  compare(byId(old.edges), byId(draft.edges), "edges");
  return lines.length ? lines.join("\n") : "No changes since publication";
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
      {old && <pre>{changes(old, current)}</pre>}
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
          act(async () => {
            if (document.querySelector(".testBench textarea.invalid"))
              throw Error("Correct invalid JSON before testing");
            set(await post("nodes/test", { node, sample }));
          })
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
function Mappings({
  fields,
  change,
  paths,
}: {
  fields: Row;
  change: (next: Row) => void;
  paths: string[];
}) {
  const [name, setName] = useState("");
  const valid = /^[A-Za-z_][A-Za-z0-9_]{0,63}$/.test(name) && !(name in fields);
  return (
    <fieldset>
      <legend>Output fields</legend>
      <datalist id="mapping-paths">
        {paths.map((p) => (
          <option key={p} value={"{{" + p + "}}"} />
        ))}
      </datalist>
      {Object.entries(fields).map(([key, value]) => (
        <div key={key}>
          <label>
            {key}
            {typeof value === "string" ? (
              <input
                list="mapping-paths"
                value={value}
                onChange={(e) => change({ ...fields, [key]: e.target.value })}
              />
            ) : (
              <JsonField
                value={value}
                change={(v) => change({ ...fields, [key]: v })}
              />
            )}
          </label>
          <button
            onClick={() => {
              const next = { ...fields };
              delete next[key];
              change(next);
            }}
          >
            Remove {key}
          </button>
        </div>
      ))}
      <input
        aria-label="New field name"
        placeholder="Field name"
        value={name}
        onChange={(e) => setName(e.target.value)}
      />
      <button
        disabled={!valid}
        onClick={() => {
          change({ ...fields, [name]: "{{input}}" });
          setName("");
        }}
      >
        Add field
      </button>
    </fieldset>
  );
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
      {node.type === "JSON_MAPPER" && (
        <Mappings
          fields={c.fields ?? {}}
          change={(v) => set("fields", v)}
          paths={[
            "input",
            "trigger",
            ...[...upstream(g, node.id)].flatMap((id) => [
              id,
              ...fieldsOf(
                run?.nodes.find((n: Row) => n.node === id)?.output,
                id,
              ),
            ]),
          ]}
        />
      )}
      {node.type === "SCHEDULED_TRIGGER" && (
        <>
          <label>
            Daily or weekly time
            <input
              type="time"
              value={
                /^0 \d+ \d+ /.test(c.cron)
                  ? [c.cron.split(" ")[2], c.cron.split(" ")[1]]
                      .map((s) => s.padStart(2, "0"))
                      .join(":")
                  : ""
              }
              onChange={(e) => {
                if (!e.target.value) return;
                const [hour, minute] = e.target.value.split(":").map(Number);
                const day = c.cron?.split(" ")[5];
                set(
                  "cron",
                  "0 " +
                    minute +
                    " " +
                    hour +
                    (/^(MON|TUE|WED|THU|FRI|SAT|SUN)$/.test(day)
                      ? " ? * " + day
                      : " * * ?"),
                );
              }}
            />
          </label>
          <label>
            Day
            <select
              value={/^0 \d+ \d+ /.test(c.cron) ? c.cron.split(" ")[5] : ""}
              onChange={(e) => {
                const time = /^0 \d+ \d+ /.test(c.cron)
                  ? c.cron.split(" ").slice(0, 3).join(" ")
                  : "0 0 9";
                set(
                  "cron",
                  time +
                    (e.target.value === "?"
                      ? " * * ?"
                      : " ? * " + e.target.value),
                );
              }}
            >
              <option disabled value="">
                Custom
              </option>
              <option value="?">Every day</option>
              {["MON", "TUE", "WED", "THU", "FRI", "SAT", "SUN"].map((d) => (
                <option key={d}>{d}</option>
              ))}
            </select>
          </label>
        </>
      )}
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
        .filter(([k]) => node.type !== "JSON_MAPPER" || k !== "fields")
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
