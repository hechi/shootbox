// SPDX-License-Identifier: AGPL-3.0-only
import type { AssetCounts, ColorLabel, Flag } from "@/api/types";
import { filterKey, type GalleryFilter } from "./gallery";

/** The five color labels, in Darktable's order (screen 15), on a photo and in the filter menu alike. */
export const trayLabels: ColorLabel[] = ["red", "yellow", "green", "blue", "purple"];
export const menuLabels = trayLabels;

/** A client's own marks on one file, as `review` gives them for a guest. */
export type Marks = { stars: number; labels: ColorLabel[]; flag: Flag | null; liked: boolean };

/** The colors after one was switched on or off, always in the order of `trayLabels`. */
export function toggled(labels: ColorLabel[], label: ColorLabel): ColorLabel[] {
  const on = labels.includes(label) ? labels.filter((l) => l !== label) : [...labels, label];
  return trayLabels.filter((l) => on.includes(l));
}

export function marksOf(
  review: { stars?: number; labels?: ColorLabel[]; flag?: Flag | null; likes?: number } | undefined,
): Marks {
  return {
    stars: Math.round(review?.stars ?? 0),
    labels: review?.labels ?? [],
    flag: review?.flag ?? null,
    liked: (review?.likes ?? 0) > 0,
  };
}

/** A file counts as selected once the client marked it in any way. The server counts the same (`marked`). */
export function isMarked(m: Marks): boolean {
  return m.stars > 0 || m.labels.length > 0 || m.flag !== null || m.liked;
}

const bump = (n: number | undefined, d: number) => Math.max(0, (n ?? 0) + d);

/** The counts after one file's marks changed from `before` to `after`, so the pills and the bar stay right. */
export function applyMarks(counts: AssetCounts, before: Marks, after: Marks): AssetCounts {
  const next: AssetCounts = { ...counts, labels: { ...counts.labels }, flags: { ...counts.flags } };
  const d = (a: boolean, b: boolean) => (b ? 1 : 0) - (a ? 1 : 0);
  next.starsFourUp = bump(counts.starsFourUp, d(before.stars >= 4, after.stars >= 4));
  next.liked = bump(counts.liked, d(before.liked, after.liked));
  next.marked = bump(counts.marked, d(isMarked(before), isMarked(after)));
  next.labelled = bump(counts.labelled, d(before.labels.length > 0, after.labels.length > 0));
  for (const l of trayLabels) {
    const d1 = d(before.labels.includes(l), after.labels.includes(l));
    if (d1 !== 0) next.labels![l] = bump(next.labels![l], d1);
  }
  if (before.flag !== after.flag) {
    if (before.flag) next.flags![before.flag] = bump(next.flags![before.flag], -1);
    if (after.flag) next.flags![after.flag] = bump(next.flags![after.flag], 1);
  }
  return next;
}

/** The pills of screen 07. "Labels" opens a menu. */
export const clientFilters: GalleryFilter[] = [
  { kind: "all" },
  { kind: "stars" },
  { kind: "labels" },
  { kind: "video" },
  { kind: "liked" },
];

/** The address of the client gallery with another filter. */
export function clientHref(token: string, filter: GalleryFilter): string {
  return filter.kind === "all" ? `/s/${token}` : `/s/${token}?f=${filterKey(filter)}`;
}

/** The initial of a name for the avatar: "Leia O." is L. */
export function initialOf(name: string): string {
  return (name.trim()[0] ?? "?").toUpperCase();
}

/** What a key does on a focused photo: 0 to 5 set the stars, H toggles the heart. */
export function keyAction(key: string): { stars: number } | { like: true } | null {
  if (/^[0-5]$/.test(key)) return { stars: Number(key) };
  if (key === "h" || key === "H") return { like: true };
  return null;
}
