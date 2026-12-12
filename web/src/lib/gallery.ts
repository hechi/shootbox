// SPDX-License-Identifier: AGPL-3.0-only
import type { AssetCounts, ColorLabel, Flag } from "@/api/types";

export type GalleryFilter =
  | { kind: "all" }
  | { kind: "stars" }
  | { kind: "labels" }
  | { kind: "label"; label: ColorLabel }
  | { kind: "flag"; flag: Flag }
  | { kind: "liked" }
  | { kind: "comments" }
  | { kind: "video" };

export type GallerySort = "name" | "date" | "likes";

export const labels: ColorLabel[] = ["red", "yellow", "green", "blue", "purple"];
export const flags: Flag[] = ["yes", "maybe", "no"];
export const sorts: GallerySort[] = ["name", "date", "likes"];
export const firstPage = 100;

export type GalleryQuery = { filter: GalleryFilter; sort: GallerySort };

type Params = Record<string, string | string[] | undefined>;

const first = (v: string | string[] | undefined) => (Array.isArray(v) ? v[0] : v);

/** Reads `?f=` and `?sort=` of the page. `f` is all, stars, labels, label-red, flag-yes, liked, comments or video. */
export function parseGalleryQuery(params: Params): GalleryQuery {
  const f = first(params.f) ?? "all";
  const sort = sorts.find((s) => s === first(params.sort)) ?? "name";
  return { filter: parseFilter(f), sort };
}

function parseFilter(f: string): GalleryFilter {
  if (f === "stars" || f === "labels" || f === "liked" || f === "comments" || f === "video")
    return { kind: f };
  const label = labels.find((l) => f === `label-${l}`);
  if (label) return { kind: "label", label };
  const flag = flags.find((x) => f === `flag-${x}`);
  if (flag) return { kind: "flag", flag };
  return { kind: "all" };
}

export function filterKey(filter: GalleryFilter): string {
  switch (filter.kind) {
    case "label":
      return `label-${filter.label}`;
    case "flag":
      return `flag-${filter.flag}`;
    default:
      return filter.kind;
  }
}

export function sameFilter(a: GalleryFilter, b: GalleryFilter): boolean {
  return filterKey(a) === filterKey(b);
}

/** The query for `GET /shoots/{id}/assets`, without the cursor. */
export function assetQuery({ filter, sort }: GalleryQuery, limit = firstPage): string {
  const p = new URLSearchParams({ sort, limit: String(limit) });
  switch (filter.kind) {
    case "stars":
      p.set("minStars", "4");
      break;
    case "labels":
      p.set("hasLabel", "true");
      break;
    case "label":
      p.set("label", filter.label);
      break;
    case "flag":
      p.set("flag", filter.flag);
      break;
    case "liked":
      p.set("liked", "true");
      break;
    case "comments":
      p.set("hasComments", "true");
      break;
    case "video":
      p.set("kind", "video");
      break;
    case "all":
      break;
  }
  return p.toString();
}

/** An address of the gallery with the filter or the order changed. Defaults are left out. */
export function galleryHref(
  shootId: string,
  query: GalleryQuery,
  change: Partial<GalleryQuery> = {},
): string {
  const next = { ...query, ...change };
  const p = new URLSearchParams();
  if (next.filter.kind !== "all") p.set("f", filterKey(next.filter));
  if (next.sort !== "name") p.set("sort", next.sort);
  const text = p.toString();
  return `/shoots/${shootId}${text ? `?${text}` : ""}`;
}

/** How many files a filter row stands for, from the counts of the first page. */
export function countFor(filter: GalleryFilter, counts: AssetCounts | undefined): number {
  if (!counts) return 0;
  switch (filter.kind) {
    case "all":
      return counts.all ?? 0;
    case "stars":
      return counts.starsFourUp ?? 0;
    case "labels":
      return labels.reduce((sum, l) => sum + (counts.labels?.[l] ?? 0), 0);
    case "label":
      return counts.labels?.[filter.label] ?? 0;
    case "flag":
      return counts.flags?.[filter.flag] ?? 0;
    case "liked":
      return counts.liked ?? 0;
    case "comments":
      return counts.withComments ?? 0;
    case "video":
      return counts.video ?? 0;
  }
}

/** Five stars, filled up to the rating. A client average such as 3.5 is rounded. */
export function starsText(stars: number): string {
  const n = Math.max(0, Math.min(5, Math.round(stars)));
  return "★".repeat(n) + "☆".repeat(5 - n);
}

/** 24000 ms is 0:24, 3725000 ms is 1:02:05. */
export function formatDuration(ms: number): string {
  const total = Math.max(0, Math.round(ms / 1000));
  const h = Math.floor(total / 3600);
  const m = Math.floor((total % 3600) / 60);
  const s = String(total % 60).padStart(2, "0");
  return h > 0 ? `${h}:${String(m).padStart(2, "0")}:${s}` : `${m}:${s}`;
}

/** "Leia O. is viewing now", "Leia O. and Rey are viewing now", "Leia O. and 2 others are viewing now". */
export function viewingText(
  t: (
    key: "gallery.viewingOne" | "gallery.viewingTwo" | "gallery.viewingMany",
    vars: Record<string, string | number>,
  ) => string,
  names: string[],
): string | null {
  const [a, b] = names;
  if (a === undefined) return null;
  if (b === undefined) return t("gallery.viewingOne", { a });
  if (names.length === 2) return t("gallery.viewingTwo", { a, b });
  return t("gallery.viewingMany", { a, others: names.length - 1 });
}

/** The query part of a gallery address ("?f=liked&sort=likes", or ""), to carry it into the lightbox and back. */
export function gallerySearch(query: GalleryQuery): string {
  const href = galleryHref("x", query);
  const i = href.indexOf("?");
  return i < 0 ? "" : href.slice(i);
}
