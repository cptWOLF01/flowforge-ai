import { it, expect } from "vitest";
import { blank } from "../api";
import { useEditor, upstream, arrange } from "./editor";
it("orders dependencies and restores edits", () => {
  const g = blank("test");
  g.nodes.push({ ...g.nodes[0], id: "other", type: "LOG" });
  g.edges.push({ id: "a", source: "trigger", target: "other" });
  expect(upstream(g, "other").has("trigger")).toBe(true);
  const store = useEditor.getState;
  store().reset(g);
  store().edit(arrange(g));
  expect(store().graph.nodes[1].position.x).toBeGreaterThan(100);
  store().undo();
  expect(store().graph).toEqual(g);
  store().redo();
  expect(store().graph).toEqual(arrange(g));
});
