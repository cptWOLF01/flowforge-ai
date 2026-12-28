import { useQuery, QueryClient } from "@tanstack/react-query";
export type Row = Record<string, any>;
export type Graph = {
  name: string;
  schemaVersion: number;
  nodes: {
    id: string;
    type: string;
    position: { x: number; y: number };
    config: Row;
  }[];
  edges: {
    id: string;
    source: string;
    target: string;
    sourceHandle?: string | null;
  }[];
};
export const blank = (name: string): Graph => ({
  name,
  schemaVersion: 1,
  nodes: [
    {
      id: "trigger",
      type: "MANUAL_TRIGGER",
      position: { x: 80, y: 160 },
      config: {},
    },
  ],
  edges: [],
});
export const client = new QueryClient({
  defaultOptions: { queries: { retry: false, refetchOnWindowFocus: false } },
});
let refreshing: Promise<any> | undefined;
export async function api(
  path: string,
  method = "GET",
  data?: unknown,
  retry = true,
): Promise<any> {
  const res = await fetch("/api/v1/" + path, {
    method,
    headers: { "Content-Type": "application/json", "X-Forge": "1" },
    body: JSON.stringify(data),
  });
  if (
    res.status === 401 &&
    retry &&
    !["auth/login", "auth/register", "auth/refresh"].includes(path)
  ) {
    try {
      await (refreshing ??= api(
        "auth/refresh",
        "POST",
        undefined,
        false,
      ).finally(() => (refreshing = undefined)));
      return api(path, method, data, false);
    } catch {
      if (path !== "auth/me") location.assign("/login");
    }
  }
  const raw = await res.text();
  let body;
  try {
    body = JSON.parse(raw);
  } catch {
    body = null;
  }
  if (!res.ok)
    throw Error(
      res.status === 409
        ? "Conflict. Check the latest saved version."
        : body?.detail ||
            (
              {
                401: "Check your login details",
                403: "Access denied",
                429: "Try again later",
              } as Row
            )[res.status] ||
            "Request failed (" + res.status + ")",
    );
  return body;
}
export const useData = <T = Row[]>(path: string) =>
  useQuery<T>({ queryKey: [path], queryFn: () => api(path), enabled: !!path });
export const post = (path: string, data?: unknown) => api(path, "POST", data);
export const refresh = () => client.invalidateQueries();
export const pretty = (obj: unknown) => JSON.stringify(obj, null, 2);
export const label = (s: string) =>
  s
    .toLowerCase()
    .replaceAll("_", " ")
    .replace(/\b\w/g, (x) => x.toUpperCase())
    .replace("Http", "HTTP")
    .replace("Json", "JSON")
    .replace("Github", "GitHub");
export const time = (s: string) => new Date(s).toLocaleString();
export function notify(message: string) {
  window.dispatchEvent(new CustomEvent("toast", { detail: message }));
}
export function act(task: () => Promise<unknown>) {
  void task().catch((e) => notify(e.message));
}
