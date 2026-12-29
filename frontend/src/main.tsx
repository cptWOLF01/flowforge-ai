import { createRoot } from "react-dom/client";
import {
  BrowserRouter,
  Routes,
  Route,
  Link,
  NavLink,
  useNavigate,
  useLocation,
  Navigate,
} from "react-router-dom";
import { QueryClientProvider } from "@tanstack/react-query";
import { useForm } from "react-hook-form";
import { z } from "zod";
import { useState } from "react";
import {
  LayoutDashboard,
  Workflow,
  Activity,
  KeyRound,
  Blocks,
  PanelsTopLeft,
  Clock3,
  Settings,
  Shield,
  ArrowRight,
  Sun,
  Moon,
  LogOut,
  Check,
} from "lucide-react";
import { client, useData, post, act, notify, type Row } from "./api";
import { Brand, Toast, Glyph } from "./components/ui";
import { Workspace } from "./pages/Workspace";
import { lazy, Suspense } from "react";
const Editor = lazy(() =>
  import("./features/Editor").then((m) => ({ default: m.Editor })),
);
import "@fontsource-variable/inter";
import "@fontsource/jetbrains-mono";
import "@xyflow/react/dist/style.css";
import "./style.css";
import "./diagram.css";

const links = [
  ["dashboard", "Overview", LayoutDashboard],
  ["workflows", "Workflows", Workflow],
  ["executions", "Executions", Activity],
  ["schedules", "Triggers", Clock3],
  ["templates", "Templates", PanelsTopLeft],
  ["integrations", "Integrations", Blocks],
  ["credentials", "Credentials", KeyRound],
  ["settings", "Settings", Settings],
  ["admin", "Administration", Shield],
] as const;
function Auth({ login }: { login: boolean }) {
  const {
    register,
    handleSubmit,
    formState: { isSubmitting },
  } = useForm<{ email: string; password: string }>();
  const nav = useNavigate();
  const [error, set] = useState("");
  return (
    <div className="welcome">
      <div className="intro">
        <Brand />
        <div className="pitch">
          <div className="eyebrow">
            <i /> WORKFLOW AUTOMATION
          </div>
          <h1>
            Connect your tools.
            <br />
            <em>Automate the rest.</em>
          </h1>
          <p>
            Build workflows on a visual canvas, test each step, and follow every
            run in real time.
          </p>
          <div className="diagram">
            <svg viewBox="0 0 500 210" preserveAspectRatio="none">
              <path d="M100 105 H390 M250 105 C335 105 300 30 390 30 M250 105 C335 105 300 180 390 180" />
            </svg>
            {[
              "WEBHOOK_TRIGGER",
              "IF",
              "HTTP_REQUEST",
              "SMTP_EMAIL",
              "POSTGRES_INSERT",
            ].map((t, i) => (
              <div className={"demo d" + i} key={t}>
                <Glyph type={t} />
                {["Webhook", "Route", "Request", "Email", "Insert row"][i]}
                <Check size={13} />
              </div>
            ))}
          </div>
        </div>
        <small>Flow Forge &nbsp; / &nbsp; Visual workflow studio</small>
      </div>
      <div className="signin">
        <form
          onSubmit={handleSubmit(async (data) => {
            try {
              if (!z.email().safeParse(data.email).success)
                throw Error("Enter a valid email address");
              const me = await post(
                login ? "auth/login" : "auth/register",
                data,
              );
              client.setQueryData(["auth/me"], me);
              nav("/dashboard");
            } catch (e) {
              set((e as Error).message);
            }
          })}
        >
          <h1>{login ? "Welcome back" : "Create your account"}</h1>
          <p>
            {login
              ? "Sign in to your workspace."
              : "Start building your first workflow."}
          </p>
          <label>
            Email address
            <input
              autoComplete="email"
              placeholder="you@company.com"
              type="email"
              required
              {...register("email")}
            />
          </label>
          <label>
            Password
            <input
              autoComplete={login ? "current-password" : "new-password"}
              placeholder="At least 10 characters"
              type="password"
              minLength={10}
              maxLength={72}
              required
              {...register("password")}
            />
          </label>
          {error && <p role="alert">{error}</p>}
          <button disabled={isSubmitting} className="primary">
            {login ? "Sign in" : "Create account"}
            <ArrowRight />
          </button>
          <p>
            {login ? "New to Flow Forge?" : "Already have an account?"}{" "}
            <Link to={login ? "/register" : "/login"}>
              {login ? "Create account" : "Sign in"}
            </Link>
          </p>
        </form>
      </div>
    </div>
  );
}
function App() {
  const path = useLocation().pathname.split("/")[1],
    nav = useNavigate();
  const { data: me, isLoading } = useData<Row>("auth/me");
  const [dark, toggle] = useState(localStorage.theme === "dark");
  const theme = (
    <button
      title="Switch theme"
      onClick={() => {
        localStorage.theme = dark ? "light" : "dark";
        toggle(!dark);
      }}
    >
      {dark ? <Sun /> : <Moon />}
    </button>
  );
  if (isLoading) return <p>Opening workspace…</p>;
  if (!me) return <Auth login={path === "login"} />;
  const logout = () =>
    act(async () => {
      await post("auth/logout");
      client.clear();
      nav("/login");
      notify("Signed out");
    });
  return (
    <div className={dark ? "app dark" : "app"}>
      {path === "editor" ? (
        <Routes>
          <Route
            path="/editor/:id"
            element={
              <Suspense fallback={<p>Opening editor…</p>}>
                <Editor theme={theme} />
              </Suspense>
            }
          />
        </Routes>
      ) : (
        <div className="shell">
          <aside>
            <Brand />
            <h4>Workspace</h4>
            {links.map(([key, title, Icon], i) =>
              key === "admin" && me.role !== "ADMIN" ? null : (
                <div key={key}>
                  {i === 4 && <h4>Resources</h4>}
                  <NavLink to={"/" + key}>
                    <Icon size={17} />
                    {title}
                  </NavLink>
                </div>
              ),
            )}
            <footer>
              <b>{me.email.slice(0, 1).toUpperCase()}</b>
              <span>{me.email}</span>
              <button title="Sign out" onClick={logout}>
                <LogOut />
              </button>
            </footer>
          </aside>
          <main>
            <header className="crumb">
              <span>
                Workspace &nbsp; / &nbsp;{" "}
                <strong>{links.find((l) => l[0] === path)?.[1]}</strong>
              </span>
              {theme}
            </header>
            <Routes>
              {links.map(([key, title]) => (
                <Route
                  key={key}
                  path={"/" + key + "/*"}
                  element={
                    <Workspace key={key} page={key} title={title} me={me} />
                  }
                />
              ))}
              <Route path="*" element={<Navigate to="/dashboard" replace />} />
            </Routes>
          </main>
        </div>
      )}
    </div>
  );
}
createRoot(document.getElementById("root")!).render(
  <QueryClientProvider client={client}>
    <BrowserRouter>
      <App />
      <Toast />
    </BrowserRouter>
  </QueryClientProvider>,
);
