// SPDX-License-Identifier: AGPL-3.0-only
import type { Asset, Shape } from "@/api/types";
import type { Translate } from "@/i18n";

/** The files shown in the strip under the photo: the current one and up to `size - 1` around it. */
export function stripWindow<T>(items: T[], index: number, size = 7): { items: T[]; start: number } {
  if (items.length <= size) return { items, start: 0 };
  const half = Math.floor(size / 2);
  const start = Math.max(0, Math.min(index - half, items.length - size));
  return { items: items.slice(start, start + size), start };
}

/** "just now", "2 min ago", "3 h ago", "4 d ago", then the date. */
export function relativeTime(t: Translate, iso: string, now: Date = new Date()): string {
  const then = new Date(iso);
  const seconds = Math.max(0, (now.getTime() - then.getTime()) / 1000);
  if (seconds < 60) return t("time.now");
  const minutes = Math.floor(seconds / 60);
  if (minutes < 60) return t("time.minutes", { count: minutes });
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return t("time.hours", { count: hours });
  const days = Math.floor(hours / 24);
  if (days < 7) return t("time.days", { count: days });
  return then.toLocaleDateString();
}

/** "Han Solo" is shown as "Han S.", as on the reference screens. A single name stays as it is. */
export function shortName(name: string): string {
  const parts = name.trim().split(/\s+/);
  if (parts.length < 2) return name.trim();
  const last = parts[parts.length - 1] ?? "";
  if (/^\p{L}\.$/u.test(last)) return parts.join(" ");
  return `${parts.slice(0, -1).join(" ")} ${last[0]?.toUpperCase() ?? ""}.`;
}

/**
 * Drops points closer than `min` to the one before, so a stroke stays well under the 2000 points the server
 * takes. Coordinates are fractions of the picture, from 0 to 1.
 */
export function simplify(points: [number, number][], min = 0.003, max = 2000): [number, number][] {
  const out: [number, number][] = [];
  for (const p of points) {
    const last = out[out.length - 1];
    if (!last || Math.hypot(p[0] - last[0], p[1] - last[1]) >= min) out.push(p);
  }
  const lastPoint = points[points.length - 1];
  if (lastPoint && out[out.length - 1] !== lastPoint && out.length > 0) out.push(lastPoint);
  if (out.length > max) {
    const step = out.length / max;
    return Array.from({ length: max }, (_, i) => out[Math.floor(i * step)]!);
  }
  return out;
}

export const clamp01 = (n: number) => Math.min(1, Math.max(0, n));

/** An SVG path for a shape on a picture of `w` by `h`. */
export function shapePath(shape: Shape, w: number, h: number): string {
  const pts = shape.points.map(([x, y]) => [(x ?? 0) * w, (y ?? 0) * h] as const);
  const [a, b] = pts;
  if (!a) return "";
  switch (shape.type) {
    case "freehand":
      return pts
        .map(([x, y], i) => `${i === 0 ? "M" : "L"}${x.toFixed(1)} ${y.toFixed(1)}`)
        .join(" ");
    case "rect":
      return b ? `M${a[0]} ${a[1]} H${b[0]} V${b[1]} H${a[0]} Z` : "";
    case "ellipse": {
      if (!b) return "";
      const cx = (a[0] + b[0]) / 2;
      const cy = (a[1] + b[1]) / 2;
      const rx = Math.abs(b[0] - a[0]) / 2;
      const ry = Math.abs(b[1] - a[1]) / 2;
      return `M${cx - rx} ${cy} A${rx} ${ry} 0 1 0 ${cx + rx} ${cy} A${rx} ${ry} 0 1 0 ${cx - rx} ${cy} Z`;
    }
    case "arrow": {
      if (!b) return "";
      const angle = Math.atan2(b[1] - a[1], b[0] - a[0]);
      const head = 14;
      const l = [b[0] - head * Math.cos(angle - 0.45), b[1] - head * Math.sin(angle - 0.45)];
      const r = [b[0] - head * Math.cos(angle + 0.45), b[1] - head * Math.sin(angle + 0.45)];
      return `M${a[0]} ${a[1]} L${b[0]} ${b[1]} M${l[0]} ${l[1]} L${b[0]} ${b[1]} L${r[0]} ${r[1]}`;
    }
    case "pin":
      return `M${a[0] - 8} ${a[1]} a8 8 0 1 0 16 0 a8 8 0 1 0 -16 0`;
  }
}

/** Where a shape's note goes: next to the last point of the shape. */
export function noteAnchor(shape: Shape): [number, number] {
  const last = shape.points[shape.points.length - 1] ?? [0, 0];
  return [last[0] ?? 0, last[1] ?? 0];
}

/**
 * Where a shape's note is written, in fractions of the picture: under a circle or box, centered; at the end of a line
 * otherwise.
 */
export function notePlace(shape: Shape): { x: number; y: number; centered: boolean } {
  if (shape.type === "ellipse" || shape.type === "rect") {
    const xs = shape.points.map((p) => p[0] ?? 0);
    const ys = shape.points.map((p) => p[1] ?? 0);
    return { x: (Math.min(...xs) + Math.max(...xs)) / 2, y: Math.max(...ys), centered: true };
  }
  const [x, y] = noteAnchor(shape);
  return { x, y, centered: false };
}

/** The shape of the picture, for fitting the stage around it. Unknown sizes are 3:2. */
export function aspectOf(asset: Pick<Asset, "width" | "height">): number {
  return asset.width && asset.height ? asset.width / asset.height : 1.5;
}
