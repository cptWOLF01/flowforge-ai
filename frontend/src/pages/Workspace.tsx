import { useNavigate, Link, useParams } from "react-router-dom";
import { useState } from "react";
import {
  Plus,
  Copy,
  Trash2,
  ArrowUpRight,
  Upload,
  Sparkles,
  ChevronRight,
  Play,
  Workflow,
  RotateCw,
} from "lucide-react";
import {
  act,
  api,
  post,
  useData,
  refresh,
  blank,
  pretty,
  label,
  time,
  notify,
  type Graph,
  type Row,
} from "../api";
import { Glyph, Badge, Modal } from "../components/ui";
import { Run } from "../features/Run";
export function Workspace({
  page,
  title,
  me,
}: {
  page: string;
  title: string;
  me: Row;
}) {
  const id = useParams()["*"];
  const nav = useNavigate();
  const [dialog, set] = useState(""),
    [q, search] = useState(""),
    [preview, show] = useState<Graph>(),
    [warning, warn] = useState(""),
    [index, move] = useState(0);
  const close = () => {
    set("");
    show(undefined);
    warn("");
  };
  const create = async (graph: Graph) => {
    const row = await post("workflows", graph);
    await refresh();
    nav("/editor/" + row.id);
  };
  const path =
    page === "integrations"
      ? "nodes"
      : page === "admin"
        ? "admin/users"
        : page === "settings"
          ? ""
          : page;
  const { data, error, isLoading } = useData<any>(
    path + (["executions", "workflows"].includes(path) ? "?page=" + index : ""),
  );
  if (page === "executions" && id)
    return (
      <article>
        <Run key={id} id={id} />
      </article>
    );
  return (
    <article>
      <header>
        <h1>{title}</h1>
        <div className="actions">
          {["dashboard", "workflows", "templates"].includes(page) && (
            <>
              {page === "workflows" && (
                <label className="button">
                  <Upload /> Import
                  <input
                    hidden
                    type="file"
                    accept=".json"
                    onChange={(e) => {
                      const f = e.target.files?.[0];
                      if (f)
                        act(async () => {
                          const created = await post(
                            "workflows/import",
                            JSON.parse(await f.text()),
                          );
                          await refresh();
                          nav("/editor/" + created.id);
                        });
                    }}
                  />
                </label>
              )}
              <button onClick={() => set("Generate draft")}>
                <Sparkles /> Generate
              </button>
              <button className="primary" onClick={() => set("New workflow")}>
                <Plus /> New workflow
              </button>
            </>
          )}
          {page === "credentials" && (
            <button className="primary" onClick={() => set("New credential")}>
              <Plus /> Add credential
            </button>
          )}
        </div>
      </header>
      {page === "settings" && (
        <section>
          <h2>{me.email}</h2>
          <p>{me.role} · Signed in with a rotating session</p>
          <details>
            <summary>Change password and revoke other sessions</summary>
            <form
              onSubmit={(e) => {
                e.preventDefault();
                const form = e.currentTarget;
                const fields = Object.fromEntries(new FormData(form));
                act(async () => {
                  await post("auth/password", fields);
                  form.reset();
                  notify("Password changed");
                });
              }}
            >
              <label>
                Current password
                <input
                  name="current"
                  type="password"
                  autoComplete="current-password"
                  required
                />
              </label>
              <label>
                New password
                <input
                  type="password"
                  name="replacement"
                  autoComplete="new-password"
                  minLength={10}
                  maxLength={72}
                  required
                />
              </label>
              <button className="primary">Change password</button>
            </form>
          </details>
          <a href="/swagger-ui/index.html" target="_blank">
            Open API documentation <ArrowUpRight size={14} />
          </a>
        </section>
      )}
      {error && <p role="alert">{error.message}</p>}
      {isLoading && <p>Loading…</p>}
      {data && page === "dashboard" && <Dashboard row={data} />}
      {data && page === "integrations" && (
        <>
          <input
            placeholder="Find a node"
            value={q}
            onChange={(e) => search(e.target.value)}
          />
          <div className="cards">
            {Object.keys(data)
              .filter((k) => label(k).toLowerCase().includes(q.toLowerCase()))
              .map((k) => (
                <section key={k}>
                  <Glyph type={k} />
                  <h3>{label(k)}</h3>
                  <p>
                    {data[k].group} ·{" "}
                    {data[k].external ? "External" : "Built in"}
                  </p>
                  <details>
                    <summary>Configuration</summary>
                    <pre>{pretty(data[k].defaults)}</pre>
                  </details>
                </section>
              ))}
          </div>
        </>
      )}
      {data && page === "templates" && (
        <div className="cards">
          {data.map((g: Graph, i: number) => (
            <section key={i}>
              <div className="actions">
                {g.nodes.slice(0, 5).map((n) => (
                  <Glyph type={n.type} key={n.id} />
                ))}
              </div>
              <h2>{g.name}</h2>
              <p>
                {g.nodes.length} steps · {label(g.nodes[0].type)}
              </p>
              <button
                onClick={() => {
                  set("Preview template");
                  show(g);
                }}
              >
                Preview <ChevronRight />
              </button>
            </section>
          ))}
        </div>
      )}
      {page === "schedules" && <Hooks />}
      {Array.isArray(data) && page !== "templates" && (
        <>
          <section className="table">
            {!data.length && <Empty />}
            {data.map((r: Row, i: number) => (
              <div className="line" key={i}>
                {page === "workflows" ? (
                  <>
                    <Link to={"/editor/" + r.id}>
                      <Workflow />
                      {r.name}
                    </Link>
                    <Badge status={r.status} />
                    <small>{time(r.updated)}</small>
                    <button
                      title="Duplicate"
                      onClick={() =>
                        act(async () => {
                          await post("workflows/" + r.id + "/duplicate");
                          await refresh();
                        })
                      }
                    >
                      <Copy />
                    </button>
                  </>
                ) : page === "credentials" ? (
                  <>
                    <strong>{r.name}</strong>
                    <code>{r.destination}</code>
                    <button
                      onClick={() =>
                        act(async () => {
                          await post("credentials/" + r.id + "/test");
                          notify("Decryption verified");
                        })
                      }
                    >
                      Verify
                    </button>
                    <button
                      title="Rotate credential"
                      onClick={() => set("Rotate " + r.id)}
                    >
                      <RotateCw />
                    </button>
                  </>
                ) : page === "executions" ? (
                  <Execution row={r} />
                ) : page === "schedules" ? (
                  <>
                    <Link to={"/editor/" + r.workflow}>{r.name}</Link>
                    <span>
                      {r.cron} · {r.zone}
                    </span>
                    <small>Next {time(r.next)}</small>
                  </>
                ) : (
                  <>
                    {r.email} · {r.role}
                  </>
                )}
                {["credentials", "workflows"].includes(page) && (
                  <button
                    title="Delete"
                    onClick={() =>
                      act(async () => {
                        if (confirm("Remove " + r.name + "?")) {
                          await api(path + "/" + r.id, "DELETE");
                          await refresh();
                        }
                      })
                    }
                  >
                    <Trash2 />
                  </button>
                )}
              </div>
            ))}
          </section>
          {["workflows", "executions"].includes(page) && (
            <div className="actions">
              <button disabled={!index} onClick={() => move(index - 1)}>
                Previous
              </button>
              {index + 1}
              <button
                disabled={data.length < (page === "workflows" ? 100 : 50)}
                onClick={() => move(index + 1)}
              >
                Next
              </button>
            </div>
          )}
        </>
      )}
      {dialog && (
        <Modal
          title={
            dialog.split(" ")[0] === "Rotate" ? "Rotate credential" : dialog
          }
          close={close}
        >
          {preview ? (
            <>
              <h2>{preview.name}</h2>
              <p>{warning}</p>
              {preview.nodes.map((n) => (
                <div className="line" key={n.id}>
                  <Glyph type={n.type} />
                  {label(n.type)} <code>{n.id}</code>
                </div>
              ))}
              <details>
                <summary>Definition</summary>
                <pre>{pretty(preview)}</pre>
              </details>
              <button
                className="primary"
                onClick={() => act(() => create(preview))}
              >
                Use draft
              </button>
            </>
          ) : (
            <form
              onSubmit={(e) => {
                e.preventDefault();
                const form = Object.fromEntries(new FormData(e.currentTarget));
                act(async () => {
                  if (dialog === "New workflow")
                    return create(blank(String(form.name)));
                  if (dialog === "Generate draft") {
                    const res = await post("ai/generate", form);
                    show(res.draft);
                    warn(res.warning);
                    return;
                  }
                  if (dialog.startsWith("Rotate"))
                    await api(
                      "credentials/" + dialog.split(" ")[1],
                      "PATCH",
                      form,
                    );
                  else await post("credentials", form);
                  close();
                  await refresh();
                });
              }}
            >
              {dialog === "Generate draft" ? (
                <Generate />
              ) : (
                <>
                  {!dialog.startsWith("Rotate") && (
                    <label>
                      Name
                      <input autoFocus name="name" required />
                    </label>
                  )}
                  {page === "credentials" && (
                    <>
                      {!dialog.startsWith("Rotate") && (
                        <label>
                          Destination
                          <input
                            name="destination"
                            required
                            placeholder="api.github.com or webhook-trigger"
                          />
                        </label>
                      )}
                      <label>
                        Secret
                        <input
                          name="secret"
                          type="password"
                          autoComplete="new-password"
                          required
                        />
                      </label>
                    </>
                  )}
                </>
              )}
              <button className="primary">
                {dialog === "Generate draft" ? "Generate preview" : "Save"}
              </button>
            </form>
          )}
        </Modal>
      )}
    </article>
  );
}
function Generate() {
  const { data } = useData("credentials");
  return (
    <>
      <label>
        Describe the automation
        <textarea
          name="prompt"
          required
          placeholder="Fetch jobs in Pune and email a summary"
        />
      </label>
      <label>
        Provider
        <select name="credentialId">
          <option value="">Local · Match a starter template</option>
          {data
            ?.filter((c) => c.destination === "api.openai.com")
            .map((c) => (
              <option value={c.id} key={c.id}>
                OpenAI · {c.name}
              </option>
            ))}
        </select>
      </label>
    </>
  );
}
function Empty() {
  return (
    <div className="empty">
      <Workflow />
      <h2>No records yet</h2>
      <Link to="/templates">Explore starter templates →</Link>
    </div>
  );
}
function Hooks() {
  const { data } = useData("webhooks");
  return (
    <section>
      <h2>Active webhooks</h2>
      {!data?.length && (
        <p>Activate a webhook workflow to see its endpoint here.</p>
      )}
      {data?.map((r) => (
        <div key={r.id}>
          <Link to={"/editor/" + r.workflow}>{r.name}</Link>
          <code> /api/v1/hooks/{r.id}</code>
        </div>
      ))}
      <h4>Schedules</h4>
    </section>
  );
}
function Execution({ row: r }: { row: Row }) {
  return (
    <>
      <Link to={"/executions/" + r.id}>
        <Play />
        {r.name}
      </Link>
      <small>
        {r.simulation ? "Simulation" : "Live"} · v{r.version}
      </small>
      <Badge status={r.status} />
      <small>{time(r.created)}</small>
    </>
  );
}
function Dashboard({ row: r }: { row: Row }) {
  const { data } = useData("executions");
  return (
    <>
      <div className="metrics">
        {Object.entries({
          Workflows: r.workflows,
          Active: r.active,
          Executions: r.total,
          Succeeded: r.succeeded,
          Failed: r.failed,
          "Success rate": r.total
            ? Math.round((100 * r.succeeded) / r.total) + "%"
            : "—",
          "Avg. runtime": r.seconds == null ? "—" : r.seconds + "s",
        }).map(([k, v]) => (
          <section key={k}>
            <small>{k}</small>
            <h2>{v}</h2>
          </section>
        ))}
      </div>
      <div className="split">
        <section>
          <h2>Run volume</h2>
          {r.trend.length ? (
            <div className="chart">
              {[...r.trend].reverse().map((d: Row) => (
                <div
                  key={d.day}
                  title={d.day + " · " + d.runs}
                  style={{
                    height:
                      (100 * d.runs) /
                        Math.max(...r.trend.map((x: Row) => x.runs)) +
                      "%",
                  }}
                >
                  <span>{d.runs}</span>
                  <small>{d.day.slice(5)}</small>
                </div>
              ))}
            </div>
          ) : (
            <p>Run a workflow to see daily volume.</p>
          )}
        </section>
        <section>
          <h2>Most used nodes</h2>
          {!r.usage.length && <p>Your draft nodes will appear here.</p>}
          {r.usage.map((n: Row) => (
            <div className="line" key={n.type}>
              <Glyph type={n.type} />
              {label(n.type)}
              <strong>{n.uses}</strong>
            </div>
          ))}
        </section>
      </div>
      <section>
        <header>
          <h2>Recent executions</h2>
          <Link to="/executions">View all →</Link>
        </header>
        {!data?.length && <Empty />}
        {data?.slice(0, 6).map((r) => (
          <div key={r.id} className="line">
            <Execution row={r} />
          </div>
        ))}
      </section>
    </>
  );
}
