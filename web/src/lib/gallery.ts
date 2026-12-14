// SPDX-License-Identifier: AGPL-3.0-only
import type { AssetCounts, ClientFeedback, ColorLabel, Flag } from "@/api/types";

export type GalleryFilter =
  | { kind: "all" }
  | { kind: "stars" }
  | { kind: "labels" }
  /** Files with any of these colors. */
  | { kind: "label"; labels: ColorLabel[] }
  | { kind: "flag"; flag: Flag }
  | { kind: "liked" }
  | { kind: "comments" }
  | { kind: "video" }
  /** What clients marked: every client, or the one with this id. */
  | { kind: "clients"; client?: string };

export type GallerySort = "name" | "date" | "likes";

export const labels: ColorLabel[] = ["red", "yellow", "green", "blue", "purple"];
export const flags: Flag[] = ["yes", "maybe", "no"];
export const sorts: GallerySort[] = ["name", "date", "likes"];
export const firstPage = 100;
const MAX_CLIENT_FILTER = 71; // "client-" and an id of at most 64 characters

export type GalleryQuery = { filter: GalleryFilter; sort: GallerySort };

type Params = Record<string, string | string[] | undefined>;

const first = (v: string | string[] | undefined) => (Array.isArray(v) ? v[0] : v);

/**
 * Reads `?f=` and `?sort=` of the page. `f` is all, stars, labels, label-red, label-red,blue (any of them), flag-yes,
 * liked, comments, video, clients or client-<id>.
 */
export function parseGalleryQuery(params: Params): GalleryQuery {
  const f = first(params.f) ?? "all";
  const sort = sorts.find((s) => s === first(params.sort)) ?? "name";
  return { filter: parseFilter(f), sort };
}

function parseFilter(f: string): GalleryFilter {
  if (f === "clients") return { kind: "clients" };
  if (f.startsWith("client-") && f.length > "client-".length && f.length <= MAX_CLIENT_FILTER)
    return { kind: "clients", client: f.slice("client-".length) };
  if (f === "stars" || f === "labels" || f === "liked" || f === "comments" || f === "video")
    return { kind: f };
  const picked = parseLabelFilter(f);
  if (picked) return { kind: "label", labels: picked };
  const flag = flags.find((x) => f === `flag-${x}`);
  if (flag) return { kind: "flag", flag };
  return { kind: "all" };
}

/** `label-red,blue` is the colors red and blue, in the order of `labels`. Each color at most once, else it is not a filter. */
function parseLabelFilter(f: string): ColorLabel[] | null {
  if (!f.startsWith("label-")) return null;
  const names = f.slice("label-".length).split(",");
  const picked = names.map((n) => labels.find((l) => l === n));
  if (picked.some((l) => l === undefined) || new Set(picked).size !== picked.length) return null;
  return labels.filter((l) => picked.includes(l));
}

/** The filter after a color was switched on or off. With none left it is no filter at all. */
export function toggleLabel(filter: GalleryFilter, label: ColorLabel): GalleryFilter {
  const have = filter.kind === "label" ? filter.labels : [];
  const next = have.includes(label) ? have.filter((l) => l !== label) : [...have, label];
  return next.length
    ? { kind: "label", labels: labels.filter((l) => next.includes(l)) }
    : { kind: "all" };
}

export function filterKey(filter: GalleryFilter): string {
  switch (filter.kind) {
    case "label":
      return `label-${filter.labels.join(",")}`;
    case "flag":
      return `flag-${filter.flag}`;
    case "clients":
      return filter.client ? `client-${filter.client}` : "clients";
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
      p.set("labels", filter.labels.join(","));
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
    case "clients":
      p.set("markedBy", filter.client ?? "clients");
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
      return counts.labelled ?? 0;
    case "label": {
      // files with two of the colors count under both, so only one color has an exact number
      const [only, ...more] = filter.labels;
      return only && more.length === 0 ? (counts.labels?.[only] ?? 0) : 0;
    }
    case "flag":
      return counts.flags?.[filter.flag] ?? 0;
    case "liked":
      return counts.liked ?? 0;
    case "comments":
      return counts.withComments ?? 0;
    case "video":
      return counts.video ?? 0;
    case "clients":
      return filter.client
        ? (counts.clients?.find((c) => c.id === filter.client)?.files ?? 0)
        : (counts.markedByClients ?? 0);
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

/** What the clients chose on a file, as the caption of a tile says it: "★ 4.3 · ♥ 3 · 2 Yes". Null when nobody did. */
export function clientLine(
  t: (key: "gallery.client.split", vars?: Record<string, string | number>) => string,
  yesNo: (flag: Flag, count: number) => string,
  c: ClientFeedback | undefined,
): string | null {
  if (!c) return null;
  const parts: string[] = [];
  if (c.rated > 0) parts.push(`★ ${c.average.toFixed(1)}`);
  if (c.likes > 0) parts.push(`♥ ${c.likes}`);
  const counts = flags.map((f) => [f, c.flags[f] ?? 0] as const);
  const top = Math.max(...counts.map(([, n]) => n));
  if (top > 0) {
    const leaders = counts.filter(([, n]) => n === top);
    const only = leaders.length === 1 ? leaders[0] : undefined;
    parts.push(only ? yesNo(only[0], only[1]) : t("gallery.client.split"));
  }
  return parts.length ? parts.join(" · ") : null;
}
