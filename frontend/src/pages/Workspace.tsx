import { PatternLibrary } from "../features/PatternLibrary";
import { Diagram, summaries } from "../features/Diagram";
import { arrange } from "../stores/editor";
import { useNavigate, Link, useParams } from "react-router-dom";
import { useState, useRef } from "react";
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
function matchesTemplate(g: Graph, query: string) {
  const terms = (s: string) =>
    s
      .toLowerCase()
      .replace(/\b(?:cancel\w*|cancl\w*|cancle\w*)\b/g, "cancel")
      .replace(/\btickets\b/g, "ticket")
      .split(/[^a-z0-9]+/)
      .filter(
        (t) =>
          t &&
          ![
            "automation",
            "automate",
            "of",
            "a",
            "the",
            "for",
            "workflow",
            "template",
            "my",
            "to",
          ].includes(t),
      );
  const text = terms(
    [g.name, summaries[g.name], ...g.nodes.map((n) => n.type)].join(" "),
  ).join(" ");
  return terms(query).every((term) => text.includes(term));
}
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
  const [description, describe] = useState(""),
    [provider, choose] = useState("auto"),
    [local, isLocal] = useState(false),
    [busy, loading] = useState(false);
  const [suggestions, suggest] = useState<string[]>([]);
  const [templateQuery, findTemplate] = useState("");
  const [libraryQuery, findLibrary] = useState("");
  const [librarySearch, restartSearch] = useState(0);
  const fileRequest =
    /read\s*binary\s*file|move\s*binary\s*data|execute\s*command/i.test(
      description,
    );
  const starterName = fileRequest
    ? "File metadata validation"
    : /ticket/i.test(description) && /canc/i.test(description)
      ? "Ticket cancellation"
      : "";
  const starters = useData<Graph[]>(
    dialog === "Generate draft" && starterName ? "templates" : "",
  );
  const starter = starters.data?.find((g) => g.name === starterName);
  const [modelSample, setModelSample] = useState<Row>();
  const [issue, setIssue] = useState("");
  const [change, editChange] = useState("");
  const [undo, setUndo] = useState<
    {
      graph: Graph;
      sample?: Row;
      warning: string;
      suggestions: string[];
      description: string;
    }[]
  >([]);
  const [answer, respond] = useState("");
  const generation = useRef(0);
  const availability = useData<{ ready: boolean }>(
    dialog === "Generate draft" ? "ai/local" : "",
  );
  const selectedProvider =
    provider === "auto" ? (availability.data?.ready ? "qwen" : "") : provider;
  const [mounted, setMounted] = useState(false);
  const [status, setStatus] = useState("");
  const [oldest, setOldest] = useState(false);
  const list = ["executions", "workflows"].includes(page) && !id;
  const filters = new URLSearchParams({
    page: String(index),
    q,
    status,
    oldest: String(oldest),
  });
  const close = () => {
    setMounted(false);
    set("");
    show(undefined);
    warn("");
    describe("");
    choose("auto");
    generation.current++;
    loading(false);
    setModelSample(undefined);
    setUndo([]);
    editChange("");
    respond("");
    setIssue("");
    isLocal(false);
    suggest([]);
  };
  const create = async (graph: Graph) => {
    const row = await post("workflows", graph);
    await refresh();
    nav("/editor/" + row.id, {
      state: modelSample ? { modelSample } : undefined,
    });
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
    page === "executions" && id ? "" : path + (list ? "?" + filters : ""),
  );
  const readyTemplates: Graph[] =
    page === "templates" && Array.isArray(data)
      ? data.filter((g: Graph) => matchesTemplate(g, templateQuery))
      : [];
  const metadata =
    page === "templates" && Array.isArray(data)
      ? data.find((g: Graph) => g.name === "File metadata validation")
      : undefined;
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
      {list && (
        <div className="actions">
          <input
            type="search"
            aria-label="Find workflow"
            placeholder="Find workflow by name"
            maxLength={150}
            value={q}
            onChange={(e) => {
              search(e.target.value);
              move(0);
            }}
          />
          <select
            aria-label="Filter status"
            value={status}
            onChange={(e) => {
              setStatus(e.target.value);
              move(0);
            }}
          >
            <option value="">All statuses</option>
            {(page === "workflows"
              ? ["DRAFT", "ACTIVE", "INACTIVE"]
              : [
                  "QUEUED",
                  "RUNNING",
                  "WAITING",
                  "PAUSING",
                  "PAUSED",
                  "CANCEL_REQUESTED",
                  "CANCELLED",
                  "NEEDS_REVIEW",
                  "FAILED",
                  "SUCCEEDED",
                ]
            ).map((s) => (
              <option key={s} value={s}>
                {label(s)}
              </option>
            ))}
          </select>
          <button
            onClick={() => {
              setOldest(!oldest);
              move(0);
            }}
          >
            {oldest ? "Oldest first" : "Newest first"}
          </button>
        </div>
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
        <>
          <form
            className="readySearch"
            onSubmit={(e) => {
              e.preventDefault();
              findLibrary(templateQuery.trim());
              restartSearch((n) => n + 1);
              requestAnimationFrame(() =>
                document
                  .querySelector(".library")
                  ?.scrollIntoView({ block: "start" }),
              );
            }}
          >
            <h2>Ready-made templates</h2>
            <input
              type="search"
              aria-label="Search ready-made templates"
              maxLength={180}
              placeholder="Search by task, e.g. ticket cancellation"
              value={templateQuery}
              onChange={(e) => findTemplate(e.target.value)}
            />
            <small>{readyTemplates.length} available</small>
            <button type="submit">Search full library</button>
          </form>
          {!readyTemplates.length && (
            <p>
              No saved template matches. Search the full library for connected
              drafts and partial starters.
            </p>
          )}
          <div className="cards templateCards">
            {readyTemplates.map((g: Graph, i: number) => (
              <section key={i}>
                <div className="actions">
                  {g.nodes.slice(0, 5).map((n) => (
                    <Glyph type={n.type} key={n.id} />
                  ))}
                </div>
                <h2>{g.name}</h2>
                <p>
                  {summaries[g.name] ||
                    g.nodes.map((n) => label(n.type)).join(" → ")}
                </p>
                <p>
                  {g.nodes.length} steps · {label(g.nodes[0].type)}
                </p>
                <button
                  onClick={() => {
                    set("Preview template");
                    show(arrange(g));
                  }}
                >
                  Preview <ChevronRight />
                </button>
              </section>
            ))}
          </div>
        </>
      )}
      {page === "templates" && (
        <PatternLibrary
          key={librarySearch}
          preview={(graph, message) => {
            set("Preview template");
            warn(message);
            show(arrange(graph));
          }}
          initialQuery={libraryQuery}
          onSearch={findLibrary}
          ready={
            libraryQuery && Array.isArray(data)
              ? data
                  .filter((g: Graph) => matchesTemplate(g, libraryQuery))
                  .map((g: Graph) => (
                    <button
                      key={g.name}
                      onClick={() => {
                        set("Preview template");
                        show(arrange(g));
                      }}
                    >
                      Preview {g.name}
                    </button>
                  ))
              : null
          }
          previewMetadata={
            metadata
              ? () => {
                  set("Preview template");
                  show(arrange(metadata));
                }
              : undefined
          }
          adapt={(p) => {
            describe(p);
            set("Generate draft");
          }}
        />
      )}
      {page === "schedules" && <Hooks />}
      {Array.isArray(data) && page !== "templates" && (
        <>
          <section className="table">
            {!data.length &&
              (list && (q || status) ? <p>No matching results</p> : <Empty />)}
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
            <Diagram
              key={description.length}
              busy={busy}
              revise={
                dialog === "Generate draft" && local ? (
                  <form
                    className="draftRevision"
                    onSubmit={async (e) => {
                      e.preventDefault();
                      if (!change.trim() || busy) return;
                      const token = ++generation.current;
                      setIssue("");
                      loading(true);
                      try {
                        const res = await post("ai/generate", {
                          prompt: description,
                          change,
                          draft: preview,
                          sample: modelSample,
                          provider: modelSample ? "qwen" : "",
                        });
                        if (token !== generation.current) return;
                        setUndo((previous) =>
                          [
                            ...previous,
                            {
                              graph: preview,
                              sample: modelSample,
                              warning,
                              suggestions,
                              description,
                            },
                          ].slice(-10),
                        );
                        describe(description + "\n" + change.trim());
                        editChange("");
                        show(arrange(res.draft));
                        setModelSample(res.sample);
                        warn(res.warning);
                        suggest(res.suggestions || []);
                      } catch (err) {
                        if (token === generation.current)
                          setIssue(
                            err instanceof Error
                              ? err.message
                              : "Could not revise the draft.",
                          );
                      } finally {
                        if (token === generation.current) loading(false);
                      }
                    }}
                  >
                    <label>
                      Refine this draft
                      <textarea
                        rows={2}
                        maxLength={500}
                        value={change}
                        readOnly={busy}
                        onChange={(e) => editChange(e.target.value)}
                        placeholder={
                          preview.nodes.some((n) => n.type === "IF")
                            ? "Change the threshold to 80"
                            : "Run every weekday at 9 am"
                        }
                      />
                    </label>
                    <div className="actions">
                      <button
                        className="primary"
                        disabled={busy || !change.trim()}
                      >
                        {busy ? "Updating…" : "Apply change"}
                      </button>
                      {undo.length > 0 && (
                        <button
                          type="button"
                          disabled={busy}
                          onClick={() => {
                            const last = undo.at(-1)!;
                            show(last.graph);
                            setModelSample(last.sample);
                            warn(last.warning);
                            suggest(last.suggestions);
                            describe(last.description);
                            setUndo(undo.slice(0, -1));
                            editChange("");
                            setIssue("");
                          }}
                        >
                          Undo change
                        </button>
                      )}
                    </div>
                    {issue && <p role="alert">{issue}</p>}
                  </form>
                ) : undefined
              }
              graph={preview}
              modelSample={modelSample}
              suggestions={suggestions}
              extend={(action) => {
                if (busy) return;
                describe(description + " then " + action);
                show(undefined);
              }}
              local={local}
              warning={warning}
              accept={() => act(() => create(preview))}
              back={
                dialog === "Generate draft"
                  ? () => {
                      show(undefined);
                      setIssue("");
                      editChange("");
                    }
                  : undefined
              }
            />
          ) : (
            <form
              onSubmit={(e) => {
                e.preventDefault();
                const form = Object.fromEntries(new FormData(e.currentTarget));
                act(async () => {
                  if (dialog === "New workflow")
                    return create(blank(String(form.name)));
                  if (dialog === "Generate draft") {
                    if (busy) return;
                    const prompt =
                      String(form.prompt) +
                      (answer.trim() ? "\n" + answer.trim() : "");
                    if (prompt.length > 2999) {
                      setIssue("Shorten the prompt and answer.");
                      return;
                    }
                    form.prompt = prompt;
                    describe(prompt);
                    respond("");
                    setUndo([]);
                    const token = ++generation.current;
                    setIssue("");
                    loading(true);
                    try {
                      const res = await post(
                        "ai/generate",
                        selectedProvider === "qwen"
                          ? { prompt: form.prompt, provider: "qwen" }
                          : form,
                      );
                      if (generation.current !== token) return;
                      setModelSample(res.sample);
                      show(arrange(res.draft));
                      isLocal(res.local);
                      suggest(res.suggestions || []);
                      warn(res.warning);
                    } catch (e) {
                      if (generation.current === token)
                        setIssue(
                          e instanceof Error ? e.message : "Generation failed",
                        );
                    } finally {
                      if (generation.current === token) loading(false);
                    }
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
                <Generate
                  description={description}
                  describe={describe}
                  provider={selectedProvider}
                  available={!!availability.data?.ready}
                  busy={busy}
                  choose={choose}
                />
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
                        Source
                        <select
                          value={mounted ? "mounted" : "encrypted"}
                          onChange={(e) =>
                            setMounted(e.target.value === "mounted")
                          }
                        >
                          <option value="encrypted">Encrypted value</option>
                          <option value="mounted">
                            Operator-mounted reference
                          </option>
                        </select>
                      </label>
                      <label>
                        {mounted ? "Secret alias" : "Secret"}
                        <input
                          key={String(mounted)}
                          name={mounted ? "secretRef" : "secret"}
                          type={mounted ? "text" : "password"}
                          autoComplete="new-password"
                          required
                        />
                      </label>
                    </>
                  )}
                </>
              )}
              {dialog === "Generate draft" && starter && (
                <div>
                  <p>
                    {fileRequest
                      ? "Binary file operations and shell commands are unavailable. This template only checks a supplied file size."
                      : "A ready-made template can simulate cancellation with a demo ticket."}
                  </p>
                  <button
                    type="button"
                    disabled={busy}
                    onClick={() => {
                      setModelSample(undefined);
                      isLocal(false);
                      suggest([]);
                      warn("");
                      setIssue("");
                      show(arrange(starter));
                    }}
                  >
                    Preview {starter.name}
                  </button>
                </div>
              )}
              {issue && <p role="alert">{issue}</p>}
              {dialog === "Generate draft" &&
                issue.startsWith("Qwen asks:") && (
                  <label>
                    Answer the question
                    <input
                      value={answer}
                      onChange={(e) => respond(e.target.value)}
                      maxLength={500}
                      placeholder="Add the missing detail"
                    />
                  </label>
                )}
              <button
                className="primary"
                disabled={
                  dialog === "Generate draft" &&
                  (busy || availability.isLoading)
                }
              >
                {dialog === "Generate draft"
                  ? busy
                    ? "Generating…"
                    : "Generate preview"
                  : "Save"}
              </button>
            </form>
          )}
        </Modal>
      )}
    </article>
  );
}
function Generate({
  available,
  busy,
  description,
  describe,
  provider,
  choose,
}: {
  description: string;
  describe: (v: string) => void;
  provider: string;
  choose: (v: string) => void;
  available: boolean;
  busy: boolean;
}) {
  const { data } = useData("credentials");
  return (
    <>
      <label>
        Describe the automation
        <textarea
          name="prompt"
          readOnly={busy}
          value={description}
          onChange={(e) => describe(e.target.value)}
          maxLength={2999}
          required
          placeholder="When a payment event arrives, validate the amount and email a receipt or failure notice."
        />
      </label>
      <label>
        Provider
        <select
          name="credentialId"
          disabled={busy}
          value={provider}
          onChange={(e) => choose(e.target.value)}
        >
          <option value="qwen" disabled={!available}>
            Qwen3 4B · Local AI{!available ? " (offline)" : ""}
          </option>
          <option value="">Local · Pattern-assisted drafts</option>
          {data
            ?.filter((c) => c.destination === "api.openai.com")
            .map((c) => (
              <option value={c.id} key={c.id}>
                OpenAI · {c.name}
              </option>
            ))}
        </select>
      </label>
      {provider === "qwen" && (
        <div aria-live="polite">
          <p>
            {busy
              ? "Planning on your computer… This may take a minute."
              : "Runs on this computer. No API key or matching template needed. Review the generated draft and test it with sample data."}
          </p>
          {!busy && (
            <button
              type="button"
              onClick={() =>
                describe(
                  "Manual trigger. If the numeric field humidity is above 65, output the text Damp, otherwise output the text Dry. Use a separate text formatter on each branch.",
                )
              }
            >
              Try a humidity alert
            </button>
          )}
          {!busy && (
            <div className="actions promptExamples">
              <button
                type="button"
                onClick={() =>
                  describe(
                    "Split the incoming text on commas, remove duplicates and count the unique items. Start manually.",
                  )
                }
              >
                Count unique items
              </button>
              <button
                type="button"
                onClick={() =>
                  describe(
                    "When a webhook arrives, if amount is at least 5000 notify Slack, otherwise log the request.",
                  )
                }
              >
                Route large orders
              </button>
            </div>
          )}
        </div>
      )}
      {!provider && (
        <>
          <p>
            Combine a trigger, an optional condition, and actions. Imported
            structures need a plain-language rewrite for local use. Review each
            step before publishing.
          </p>
          <h4>Try an automation</h4>
          <div className="actions">
            {[
              "Payment status notifications",
              "Webhook, if amount exceeds 100 then Slack otherwise log",
              "Daily API report by email",
              "Webhook to Slack and Discord",
              "Job alerts in Pune",
            ].map((p) => (
              <button key={p} type="button" onClick={() => describe(p)}>
                {p}
              </button>
            ))}
          </div>
        </>
      )}
      <p>
        Use sample data only. Leave passwords and API keys out of the prompt.
      </p>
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
