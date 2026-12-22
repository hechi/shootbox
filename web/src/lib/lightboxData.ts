// SPDX-License-Identifier: AGPL-3.0-only
import type { Asset, AssetPage, Comment, Annotation } from "@/api/types";
import { countFor, type GalleryFilter } from "./gallery";
import { stripWindow } from "./lightbox";

/** Reads one path of the API, as the photographer or as a guest. */
export type Fetcher = <T>(path: string) => Promise<T>;

const MAX_PAGES = 25;

export type Neighbours = {
  index: number;
  total: number;
  previous: Asset | null;
  next: Asset | null;
  /** The first file, when this one is the last of several: "next" starts again from there. */
  wrapTo: Asset | null;
  strip: Asset[];
};

/**
 * Finds a file in the list as the gallery shows it (same filter and order), with the files before and after it.
 * `query` is the list query with its page size (200 reads fastest). The list is read page by page from the start,
 * up to 25 pages. A file the filter leaves out still opens, alone.
 */
export async function neighbours(
  get: Fetcher,
  shootId: string,
  query: string,
  filter: GalleryFilter,
  assetId: string,
): Promise<Neighbours | null> {
  const seen: Asset[] = [];
  let cursor: string | null | undefined;
  let total = 0;
  for (let page = 0; page < MAX_PAGES; page++) {
    const suffix = cursor ? `&cursor=${encodeURIComponent(cursor)}` : "";
    const res = await get<AssetPage>(`/shoots/${shootId}/assets?${query}${suffix}`);
    if (page === 0) total = countFor(filter, res.counts);
    seen.push(...res.items);
    cursor = res.nextCursor;
    const index = seen.findIndex((a) => a.id === assetId);
    // keep reading one more page when the file is the last one so far, for its next neighbour
    if (index >= 0 && (index < seen.length - 1 || !cursor)) {
      const { items } = stripWindow(seen, index);
      return {
        index,
        total: Math.max(total, seen.length),
        previous: seen[index - 1] ?? null,
        next: seen[index + 1] ?? null,
        wrapTo: index > 0 && index === seen.length - 1 ? seen[0]! : null,
        strip: items,
      };
    }
    if (!cursor) break;
  }
  return null;
}

export type LightboxData = {
  asset: Asset;
  comments: Comment[];
  annotations: Annotation[];
  neighbours: Neighbours;
};

/** Everything the lightbox shows for one file. */
export async function lightboxData(
  get: Fetcher,
  shootId: string,
  query: string,
  filter: GalleryFilter,
  assetId: string,
  tools: { comments?: boolean; annotations?: boolean } = {},
  clipQuery?: string,
): Promise<LightboxData> {
  const [asset, comments, annotations, near] = await Promise.all([
    get<Asset>(`/assets/${assetId}`),
    tools.comments === false
      ? Promise.resolve({ items: [] as Comment[] })
      : get<{ items: Comment[] }>(`/assets/${assetId}/comments`),
    tools.annotations === false
      ? Promise.resolve({ items: [] as Annotation[] })
      : get<{ items: Annotation[] }>(`/assets/${assetId}/annotations`),
    neighbours(get, shootId, query, filter, assetId),
  ]);
  // a clip goes through the clips (screen 18: "3 / 6 clips"), whatever the gallery's filter was
  const clips =
    asset.kind === "video" && filter.kind !== "video" && clipQuery
      ? await neighbours(get, shootId, clipQuery, { kind: "video" }, assetId)
      : null;
  return {
    asset,
    comments: comments.items,
    annotations: annotations.items,
    neighbours: clips ??
      near ?? { index: 0, total: 1, previous: null, next: null, wrapTo: null, strip: [asset] },
  };
}
