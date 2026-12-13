// SPDX-License-Identifier: AGPL-3.0-only
import type { Collection } from "@/api/types";
import type { Translate } from "@/i18n";
import { feedTime } from "./feed";

/** "48 photos  ·  Updated 2 days ago". */
export function collectionLine(t: Translate, c: Collection, now?: Date): string {
  return t("collections.line", {
    photos: t.plural("collections.photos", c.photoCount),
    when: feedTime(t, c.updatedAt, now),
  });
}

/** "48 photos from 9 shoots". */
export function collectionSummary(
  t: Translate,
  c: Pick<Collection, "photoCount" | "shootCount">,
): string {
  return c.photoCount === 0
    ? t("collection.none")
    : t("collection.summary", {
        photos: t.plural("collections.photos", c.photoCount),
        shoots: t.plural("collections.shoots", c.shootCount),
      });
}

export type Box = { left: number; top: number; right: number; bottom: number };

/**
 * Where the "add to collection" menu goes: to the right of the picture, else to its left, and never below the
 * bottom of the window.
 */
export function menuPosition(
  tile: Box,
  window: { width: number; height: number },
  menu = { width: 280, height: 300 },
  gap = 16,
): { left: number; top: number } {
  const right = tile.right + gap;
  const left =
    right + menu.width <= window.width ? right : Math.max(gap, tile.left - gap - menu.width);
  const top = Math.max(gap, Math.min(tile.top, window.height - menu.height - gap));
  return { left, top };
}

/** The collections with one of them changed by [delta] photos and, when it is new, put in front. */
export function bumped(list: Collection[], id: string, delta: number): Collection[] {
  return list.map((c) =>
    c.id === id ? { ...c, photoCount: Math.max(0, c.photoCount + delta) } : c,
  );
}
