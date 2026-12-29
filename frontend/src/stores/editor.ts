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
  for (let i = 0; i < g.nodes.length; i++)
    for (const e of g.edges)
      levels.set(
        e.target,
        Math.max(levels.get(e.target) || 0, (levels.get(e.source) || 0) + 1),
      );
  const counts = Object.groupBy(g.nodes, (n) => levels.get(n.id) || 0);
  const height = Math.max(
    1,
    ...Object.values(counts).map((col) => col!.length),
  );
  const rows: Record<number, number> = {};
  return {
    ...g,
    nodes: g.nodes.map((n) => {
      const col = levels.get(n.id) || 0;
      const row = rows[col] || 0;
      rows[col] = row + 1;
      return {
        ...n,
        position: {
          x: 60 + col * 324,
          y: 100 + (height - counts[col]!.length) * 105 + row * 210,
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
