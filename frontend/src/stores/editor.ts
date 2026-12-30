import { create } from "zustand";
import { blank, type Graph } from "../api";
type Store = {
  graph: Graph;
  past: Graph[];
  future: Graph[];
  reset: (g: Graph) => void;
  edit: (g: Graph, track?: boolean) => void;
  undo: () => void;
  redo: () => void;
};
export const useEditor = create<Store>((set) => ({
  graph: blank("New workflow"),
  past: [],
  future: [],
  reset: (graph) => set({ graph, past: [], future: [] }),
  edit: (graph, track = true) =>
    set((s) => ({
      graph,
      past: track ? [...s.past.slice(-59), s.graph] : s.past,
      future: [],
    })),
  undo: () =>
    set((s) =>
      s.past.length
        ? {
            graph: s.past.at(-1)!,
            past: s.past.slice(0, -1),
            future: [s.graph, ...s.future],
          }
        : {},
    ),
  redo: () =>
    set((s) =>
      s.future.length
        ? {
            graph: s.future[0],
            past: [...s.past, s.graph],
            future: s.future.slice(1),
          }
        : {},
    ),
}));
export function arrange(g: Graph) {
  const levels = new Map<string, number>();
  const parents = Map.groupBy(g.edges, (e) => e.target);
  const children = Map.groupBy(g.edges, (e) => e.source);
  const remaining = new Map(
    g.nodes.map((n) => [n.id, parents.get(n.id)?.length ?? 0]),
  );
  const queue = g.nodes.filter((n) => !remaining.get(n.id)).map((n) => n.id);
  for (const id of queue) {
    for (const e of children.get(id) ?? []) {
      levels.set(
        e.target,
        Math.max(levels.get(e.target) ?? 0, (levels.get(id) ?? 0) + 1),
      );
      const pending = (remaining.get(e.target) ?? 1) - 1;
      remaining.set(e.target, pending);
      if (!pending) queue.push(e.target);
    }
  }
  if (queue.length !== g.nodes.length) return g;
  const counts = Object.groupBy(g.nodes, (n) => levels.get(n.id) || 0);
  const height = Math.max(
    1,
    ...Object.values(counts).map((col) => col!.length),
  );
  // Follow each parent's port order, even when the imported node list is shuffled.
  const y = new Map<string, number>();
  for (const col of Object.values(counts)) {
    if (!col) continue;
    const target = (id: string) => {
      const incoming = parents.get(id) ?? [];
      if (!incoming.length) return 0;
      return (
        incoming.reduce(
          (sum, e) =>
            sum +
            (y.get(e.source) ?? 0) +
            (e.sourceHandle === "true"
              ? -24
              : e.sourceHandle === "false"
                ? 24
                : e.sourceHandle === "error"
                  ? 48
                  : 0),
          0,
        ) / incoming.length
      );
    };
    col.sort((a, b) => target(a.id) - target(b.id));
    const center = 100 + (height - 1) * 92;
    const preferred = col.map((n, i) =>
      parents.has(n.id)
        ? target(n.id)
        : center + (i - (col.length - 1) / 2) * 184,
    );
    const top = Math.max(
      100,
      Math.min(
        100 + (height - col.length) * 184,
        preferred.reduce((a, b) => a + b, 0) / col.length -
          (col.length - 1) * 92,
      ),
    );
    col.forEach((n, i) => y.set(n.id, top + i * 184));
  }
  return {
    ...g,
    nodes: g.nodes.map((n) => {
      const col = levels.get(n.id) || 0;
      return {
        ...n,
        position: {
          x: 60 + col * 324,
          y: y.get(n.id)!,
        },
      };
    }),
  };
}
export function upstream(g: Graph, id: string) {
  const ids = new Set([id]);
  for (let i = 0; i < g.nodes.length; i++)
    for (const e of g.edges) if (ids.has(e.target)) ids.add(e.source);
  ids.delete(id);
  return ids;
}
