// SPDX-License-Identifier: AGPL-3.0-only
import type { Annotation, Comment } from "@/api/types";

export type Range = { startMs: number; endMs?: number };

export const SPEEDS = [1, 1.5, 2, 0.5] as const;
/** One frame, for the "," and "." keys. Clips are shown at 30 frames a second. */
export const FRAME_MS = 1000 / 30;
/** A point comment or drawing stays on the picture this long. */
export const POINT_WINDOW_MS = 2000;

/** The next playback speed: 1×, 1.5×, 2×, 0.5×, 1×. */
export function nextSpeed(rate: number): number {
  const i = SPEEDS.findIndex((s) => s === rate);
  return SPEEDS[(i + 1) % SPEEDS.length] ?? 1;
}

/** Where on the track (0 to 1) a time is. */
export function fraction(ms: number, durationMs: number): number {
  if (!(durationMs > 0)) return 0;
  return Math.min(1, Math.max(0, ms / durationMs));
}

/** The range a drag from `a` to `b` (fractions of the track) selects. A drag shorter than half a percent is a click. */
export function dragRange(a: number, b: number, durationMs: number): Range | null {
  if (Math.abs(b - a) < 0.005) return null;
  const from = Math.round(Math.min(a, b) * durationMs);
  const to = Math.round(Math.max(a, b) * durationMs);
  return { startMs: from, endMs: to };
}

/** The timecode a comment is sent with: the selected range, else the moment now. Whole seconds apart need no range. */
export function commentTimecode(selection: Range | null, nowMs: number, durationMs: number): Range {
  const cap = (ms: number) => Math.max(0, Math.min(Math.round(ms), Math.max(0, durationMs - 1)));
  if (selection?.endMs !== undefined)
    return { startMs: cap(selection.startMs), endMs: cap(selection.endMs) };
  return { startMs: cap(selection?.startMs ?? nowMs) };
}

/** Whether something at `range` is on show at `ms`: inside its range, or within two seconds after its point. */
export function onShow(range: Range | undefined, ms: number): boolean {
  if (!range) return false;
  const end = range.endMs ?? range.startMs + POINT_WINDOW_MS;
  return ms >= range.startMs && ms <= end;
}

export type Marker = { id: string; at: number; kind: "comment" | "annotation" };

/** The marks above the track, one for each comment or drawing that sits on the timeline, in time order. */
export function markers(
  comments: Comment[],
  annotations: Annotation[],
  durationMs: number,
): Marker[] {
  const out: Marker[] = [];
  for (const c of comments)
    if (c.timecode)
      out.push({ id: c.id, at: fraction(c.timecode.startMs, durationMs), kind: "comment" });
  for (const a of annotations)
    if (a.timecode)
      out.push({ id: a.id, at: fraction(a.timecode.startMs, durationMs), kind: "annotation" });
  return out.sort((x, y) => x.at - y.at);
}

/** The drawings that show at `ms`. A drawing without a time shows all the time. */
export function visibleAnnotations(items: Annotation[], ms: number): Annotation[] {
  return items.filter((a) => !a.timecode || onShow(a.timecode, ms));
}
