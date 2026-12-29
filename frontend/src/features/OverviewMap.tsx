import {
  MiniMap,
  useStore,
  useReactFlow,
  type MiniMapNodeProps,
} from "@xyflow/react";
import { symbolFor } from "../components/ui";
import { label } from "../api";
function Links() {
  const nodes = useStore((s) => s.nodes);
  const edges = useStore((s) => s.edges);
  const points = new Map(nodes.map((n) => [n.id, n.position]));
  return (
    <g
      stroke="var(--muted)"
      strokeWidth={8}
      fill="none"
      opacity=".6"
      pointerEvents="none"
    >
      {edges.map((e) => {
        const a = points.get(e.source),
          b = points.get(e.target);
        if (!a || !b) return null;
        const x = a.x + 103,
          y = a.y + 59,
          u = b.x + 103,
          v = b.y + 59,
          mid = (x + u) / 2;
        return <path key={e.id} d={`M${x},${y} H${mid} V${v} H${u}`} />;
      })}
    </g>
  );
}
function MiniIcon({
  id,
  x,
  y,
  width,
  height,
  selected,
  onClick,
}: MiniMapNodeProps) {
  const data = useStore((s) => s.nodeLookup.get(id)?.data);
  const first = useStore((s) => s.nodes[0]?.id === id);
  const type = String(data?.type || "");
  const [Icon, tone] = symbolFor(type);
  const color = selected
    ? "var(--accent)"
    : data?.state === "FAILED"
      ? "#ed715f"
      : (
          {
            mint: "#13b69f",
            coral: "#ed8667",
            amber: "#e3a62f",
            sky: "#549aff",
          } as Record<string, string>
        )[tone] || "var(--muted)";
  return (
    <>
      {first && <Links />}
      <g
        className="miniIcon"
        transform={`translate(${x + width / 2},${y + height / 2})`}
        onClick={(e) => {
          e.stopPropagation();
          onClick?.(e, id);
        }}
      >
        <title>
          {label(type)} · {id}
        </title>
        <circle
          r={83}
          fill="var(--surface)"
          stroke={color}
          strokeWidth={selected ? 15 : 7}
        />
        <Icon x={-54} y={-54} size={108} stroke={color} strokeWidth={2.2} />
      </g>
    </>
  );
}
export function OverviewMap({ select }: { select: (ids: string[]) => void }) {
  const flow = useReactFlow();
  return (
    <MiniMap
      position="bottom-left"
      ariaLabel="Workflow overview"
      className="overviewMap"
      style={{ width: 244, height: 134 }}
      pannable
      zoomable
      nodeComponent={MiniIcon}
      bgColor="var(--surface)"
      maskColor="color-mix(in srgb,var(--bg) 54%,transparent)"
      maskStrokeColor="var(--accent)"
      maskStrokeWidth={1.5}
      onNodeClick={(_, n) => {
        select([n.id]);
        void flow.setCenter(n.position.x + 103, n.position.y + 59, {
          zoom: 1,
          duration: 250,
        });
      }}
    />
  );
}
