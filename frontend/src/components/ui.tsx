import { useState, useEffect, type ReactNode } from "react";
import { Link } from "react-router-dom";
import {
  Workflow,
  TextCursorInput,
  Replace,
  ListOrdered,
  Calculator,
  Binary,
  CalendarDays,
  Combine,
  FileText,
  ListChecks,
  ShieldCheck,
  ListFilter,
  ScrollText,
  Timer,
  Hash,
  Globe,
  MousePointer2,
  GitBranch,
  Clock3,
  Database,
  Mail,
  Braces,
  Webhook,
  MessageSquare,
  Code2,
  Split,
  Sparkles,
  OctagonAlert,
  CheckCircle2,
  LoaderCircle,
  Circle,
  X,
  TriangleAlert,
  PauseCircle,
} from "lucide-react";
import { label, pretty, type Row } from "../api";
export function symbolFor(type: string): [typeof Workflow, string] {
  const transform: Record<string, typeof Workflow> = {
    TEXT_SPLIT: Split,
    TEXT_JOIN: Combine,
    TEXT_REPLACE: Replace,
    COUNT_ITEMS: ListOrdered,
    LIST_ITEM: ListChecks,
    ROUND_NUMBER: Calculator,
    BASE64_ENCODE: Binary,
    DATE_FORMATTER: CalendarDays,
    TEXT_FORMATTER: FileText,
    REMOVE_DUPLICATES: ListChecks,
    JSON_MAPPER: TextCursorInput,
  };
  if (transform[type]) return [transform[type], "sky"];
  if (type === "SLACK_WEBHOOK") return [Hash, "sky"];
  if (type === "VALIDATION") return [ShieldCheck, "sky"];
  if (type === "LOG") return [ScrollText, "slate"];
  if (type === "DELAY") return [Timer, "amber"];
  if (type === "ARRAY_FILTER" || type === "FILTER")
    return [ListFilter, "amber"];
  return type.includes("TRIGGER")
    ? [
        type === "MANUAL_TRIGGER"
          ? MousePointer2
          : type === "WEBHOOK_TRIGGER"
            ? Webhook
            : Clock3,
        "mint",
      ]
    : type.includes("HTTP")
      ? [Globe, "sky"]
      : type.includes("GITHUB")
        ? [Code2, "sky"]
        : type.includes("POSTGRES")
          ? [Database, "sky"]
          : type.includes("EMAIL")
            ? [Mail, "coral"]
            : type.includes("WEBHOOK")
              ? [MessageSquare, "coral"]
              : ["IF", "FILTER", "SWITCH"].includes(type)
                ? [GitBranch, "amber"]
                : ["MERGE", "SPLIT"].includes(type)
                  ? [Split, "amber"]
                  : [
                        "TEXT_GENERATION",
                        "CLASSIFICATION",
                        "SUMMARISATION",
                      ].includes(type)
                    ? [Sparkles, "mint"]
                    : [Braces, "slate"];
}
export function Glyph({ type }: { type: string }) {
  const [Icon, color] = symbolFor(type);
  return (
    <span className={"glyph " + color}>
      <Icon size={18} />
    </span>
  );
}
export function Brand() {
  return (
    <Link className="brand" to="/">
      <span>
        <Workflow size={22} strokeWidth={2.4} />
      </span>
      Flow Forge
    </Link>
  );
}
export function Badge({ status }: { status: string }) {
  const Icon = ["SUCCEEDED", "ACTIVE"].includes(status)
    ? CheckCircle2
    : status === "FAILED"
      ? OctagonAlert
      : status === "RUNNING"
        ? LoaderCircle
        : status === "NEEDS_REVIEW"
          ? TriangleAlert
          : status === "PAUSED"
            ? PauseCircle
            : Circle;
  return (
    <span className={"badge " + status}>
      <Icon size={13} />
      {label(status)}
    </span>
  );
}
export function Modal({
  title,
  children,
  close,
}: {
  title: string;
  children: ReactNode;
  close: () => void;
}) {
  return (
    <div
      className="shade"
      onMouseDown={(e) => e.target === e.currentTarget && close()}
    >
      <section role="dialog">
        <header>
          <h2>{title}</h2>
          <button aria-label="Close" onClick={close}>
            <X />
          </button>
        </header>
        {children}
      </section>
    </div>
  );
}
export function Toast() {
  const [msg, set] = useState("");
  useEffect(() => {
    let t: number;
    function show(e: Event) {
      set((e as CustomEvent).detail);
      clearTimeout(t);
      t = window.setTimeout(() => set(""), 5000);
    }
    window.addEventListener("toast", show);
    return () => window.removeEventListener("toast", show);
  }, []);
  return msg ? (
    <div role="status" className="toast">
      {msg}
    </div>
  ) : null;
}
export function JsonField({
  value,
  change,
}: {
  value: unknown;
  change: (v: Row) => void;
}) {
  const [raw, set] = useState(pretty(value));
  const [bad, error] = useState(false);
  useEffect(() => {
    if (!bad && pretty(JSON.parse(raw)) !== pretty(value)) set(pretty(value));
  }, [value]);
  return (
    <>
      <textarea
        className={bad ? "invalid" : ""}
        value={raw}
        onChange={(e) => {
          set(e.target.value);
          try {
            change(JSON.parse(e.target.value));
            error(false);
          } catch {
            error(true);
          }
        }}
      />
      {bad && <small>Invalid JSON · last valid value retained</small>}
    </>
  );
}
