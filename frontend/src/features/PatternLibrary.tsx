import { useState } from "react";
import { Search, CornerDownRight, ArrowRight } from "lucide-react";
import { useData, api, act, label, type Graph } from "../api";

type Pattern = {
  description: string;
  id: number;
  mode: "CONNECTED" | "PARTIAL" | "REFERENCE";
  actions: string[];
  category: string;
  steps: string[];
  links: string;
  occurrences: number;
  synthetic: number;
};
type Matches = {
  connected: number;
  partial: number;
  records: number;
  distinct: number;
  matches: number;
  items: Pattern[];
};

function name(type: string) {
  return type
    .replace(/([a-z])([A-Z])/g, "$1 $2")
    .replace(/^./, (s) => s.toUpperCase());
}
function structure(p: Pattern) {
  return p.links
    .split(",")
    .filter(Boolean)
    .map((link) => {
      const [a, port, b] = link.split(":").map(Number);
      return (
        a +
        1 +
        ". " +
        name(p.steps[a]) +
        " (output " +
        (port + 1) +
        ") → " +
        (b + 1) +
        ". " +
        name(p.steps[b])
      );
    });
}

// Only map named capabilities to a new prompt. Imported settings never become executable configuration.
function starter(p: Pattern) {
  const types = p.steps.map((t) => t.toLowerCase());
  const actions: string[] = [];
  const supports = (...aliases: string[]) =>
    aliases.some((t) => types.includes(t));
  if (supports("httprequest")) actions.push("fetch API data");
  if (supports("wait")) actions.push("delay 5 seconds");
  if (supports("summarize", "summarizationchain")) actions.push("summarize");
  const channels = [];
  if (supports("slack")) channels.push("Slack");
  if (supports("discord")) channels.push("Discord");
  if (supports("emailsend", "gmail", "microsoftoutlook"))
    channels.push("email");
  if (channels.length) actions.push(channels.join(" and "));
  const start = supports("webhook", "webhooktrigger")
    ? "Webhook"
    : supports("scheduletrigger", "cron", "crontrigger")
      ? "Daily at 9 AM UTC"
      : "Manual trigger";
  return actions.length ? start + " then " + actions.join(" then ") : "";
}
export function PatternLibrary({
  preview,
  adapt,
  previewMetadata,
  onSearch,
  initialQuery,
  ready,
}: {
  preview: (g: Graph, warning: string) => void;
  adapt: (text: string) => void;
  previewMetadata?: () => void;
  onSearch: (s: string) => void;
  initialQuery: string;
  ready: import("react").ReactNode;
}) {
  const [text, type] = useState(initialQuery),
    [mode, filter] = useState("ALL"),
    [query, search] = useState(initialQuery),
    [page, move] = useState(0);
  const { data, error } = useData<Matches>(
    "patterns?" + new URLSearchParams({ q: query, page: String(page), mode }),
  );
  return (
    <section className="library">
      <header>
        <div>
          <h2>Automation library</h2>
          <p>
            {data
              ? data.records.toLocaleString() +
                " source examples · " +
                data.distinct.toLocaleString() +
                " patterns"
              : "Reference library"}
          </p>
        </div>
        <form
          onSubmit={(e) => {
            e.preventDefault();
            move(0);
            search(text.trim());
            onSearch(text.trim());
          }}
        >
          <input
            type="search"
            aria-label="Find a pattern"
            placeholder="Try Slack, webhook or CRM"
            maxLength={180}
            value={text}
            onChange={(e) => type(e.target.value)}
          />
          <select
            aria-label="Conversion type"
            value={mode}
            onChange={(e) => {
              filter(e.target.value);
              move(0);
              search(text.trim());
              onSearch(text.trim());
            }}
          >
            <option value="ALL">All patterns</option>
            <option value="CONNECTED">Connected drafts</option>
            <option value="PARTIAL">Distinct partial starters</option>
            <option value="REFERENCE">Reference only</option>
          </select>
          <button>
            <Search />
            Search
          </button>
        </form>
        {ready && <div className="actions">{ready}</div>}
      </header>
      <p>
        Community and synthetic examples from{" "}
        <a
          href="https://huggingface.co/datasets/Ker102/n8n-mega-workflows"
          target="_blank"
          rel="noreferrer"
        >
          n8n Mega Workflows
        </a>{" "}
        and{" "}
        <a
          href="https://huggingface.co/datasets/openbmb/WorkflowLLM"
          target="_blank"
          rel="noreferrer"
        >
          WorkflowBench
        </a>
        .
        {data &&
          " " +
            data.connected.toLocaleString() +
            " patterns keep their connections. " +
            data.partial.toLocaleString() +
            " offer partial starters. Different patterns may produce the same draft."}
      </p>
      {error ? (
        <p role="alert">{error.message}</p>
      ) : !data ? (
        <p>Searching…</p>
      ) : (
        <>
          <div className="patternRows">
            {data.items.map((p, i) => (
              <details key={p.id}>
                <summary>
                  <strong>{p.category}</strong>
                  <span>
                    {p.steps.slice(0, 5).map((t, j) => (
                      <span key={j}>{name(t)}</span>
                    ))}
                    {p.steps.length > 5 && "+" + (p.steps.length - 5)}
                  </span>
                  <small>
                    {p.description.startsWith("Local adaptation")
                      ? "Local adaptation"
                      : p.mode === "CONNECTED"
                        ? "Connected draft"
                        : p.mode === "PARTIAL"
                          ? "Partial starter"
                          : "Reference only"}
                  </small>
                </summary>
                <p>
                  {p.steps.length} steps · {p.occurrences} examples ·{" "}
                  {p.synthetic} marked synthetic.
                </p>
                {p.mode !== "REFERENCE" && (
                  <div className="starter">
                    <strong>{p.actions.map(label).join(" · ")}</strong>
                    {p.description.startsWith("Local adaptation") && (
                      <p>
                        Only the actions listed above are included. The source
                        step list below is for comparison.
                      </p>
                    )}
                    <p>
                      {p.mode === "CONNECTED"
                        ? "Preserves the recorded main connections with sample settings."
                        : p.description}
                    </p>
                    <button
                      onClick={() =>
                        act(async () => {
                          const result = await api(
                            "patterns/" + p.id + "/preview",
                          );
                          preview(result.draft, result.warning);
                        })
                      }
                    >
                      {p.description.startsWith("Local adaptation")
                        ? "Preview local adaptation"
                        : p.mode === "CONNECTED"
                          ? "Preview connected draft"
                          : "Preview partial starter"}{" "}
                      <ArrowRight />
                    </button>
                  </div>
                )}
                <div className="paths">
                  {structure(p).map((path) => (
                    <div key={path}>
                      <CornerDownRight />
                      {path}
                    </div>
                  ))}
                  {!p.links &&
                    "No main connections recorded. Actions: " +
                      p.steps.map(name).join(", ")}
                </div>
                {starter(p) && (
                  <div className="starter">
                    <strong>Local starting point</strong>
                    <p>{starter(p)}</p>
                    <small>
                      Simplified sequence with sample settings. Other apps,
                      filters and branches are excluded.
                    </small>
                    <button onClick={() => adapt(starter(p))}>
                      Use supported steps <ArrowRight />
                    </button>
                  </div>
                )}
                {p.steps.some((t) =>
                  /^(readBinaryFile|moveBinaryData|executeCommand)$/i.test(t),
                ) ? (
                  <div className="starter">
                    <strong>Reference only</strong>
                    <p>
                      Binary file operations and command execution are
                      unavailable. You can check supplied file metadata instead.
                    </p>
                    {previewMetadata && (
                      <button onClick={previewMetadata}>
                        Preview file size check <ArrowRight />
                      </button>
                    )}
                  </div>
                ) : (
                  <button
                    onClick={() =>
                      adapt(
                        (
                          "Build a " +
                          p.category +
                          " workflow using " +
                          p.steps.map(name).join(", ") +
                          ". Main connections: " +
                          structure(p).join("; ")
                        ).slice(0, 2900),
                      )
                    }
                  >
                    Adapt prompt <ArrowRight />
                  </button>
                )}
              </details>
            ))}
          </div>
          <footer>
            <small>
              {data.matches
                ? page * 6 +
                  1 +
                  "–" +
                  (page * 6 + data.items.length) +
                  " of " +
                  data.matches.toLocaleString()
                : "No matching reference patterns"}
            </small>
            <button disabled={!page} onClick={() => move(page - 1)}>
              Previous
            </button>
            <button
              disabled={(page + 1) * 6 >= data.matches}
              onClick={() => move(page + 1)}
            >
              Next
            </button>
          </footer>
        </>
      )}
    </section>
  );
}
