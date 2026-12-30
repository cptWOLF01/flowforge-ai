import { it, expect } from "vitest";
import { blank } from "../api";
import { useEditor, upstream, arrange } from "./editor";
it("keeps shuffled branch paths in port order through a join", () => {
  const g = blank("Branches");
  for (const id of ["no", "yes", "noEnd", "yesEnd", "join", "check"])
    g.nodes.push({ ...g.nodes[0], id, type: id === "check" ? "IF" : "LOG" });
  for (const [source, target, sourceHandle] of [
    ["trigger", "check", "success"],
    ["check", "no", "false"],
    ["check", "yes", "true"],
    ["yes", "yesEnd", "success"],
    ["no", "noEnd", "success"],
    ["noEnd", "join", "success"],
    ["yesEnd", "join", "success"],
  ])
    g.edges.push({ source, target, sourceHandle, id: source + target });
  const placed = arrange(g);
  const y = (id: string) => placed.nodes.find((n) => n.id === id)!.position.y;
  expect(y("yes")).toBeLessThan(y("no"));
  expect(y("yesEnd")).toEqual(y("yes"));
  expect(y("join")).toEqual((y("yesEnd") + y("noEnd")) / 2);
  expect(arrange(placed)).toEqual(placed);
});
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
