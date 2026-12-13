// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { Asset, AssetPage, Collection } from "@/api/types";
import { AddToCollection } from "@/components/collections/AddToCollection";
import type { Box } from "@/lib/collections";
import { useT } from "@/i18n/provider";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useRef, useState, type KeyboardEvent } from "react";
import { clientLine } from "@/lib/gallery";
import styles from "./AssetGrid.module.css";
import { AssetTile } from "./AssetTile";
import { useGalleryView } from "./GalleryView";

/** The step of the arrow keys: one file left or right, one row up or down. */
export function nextIndex(
  key: string,
  index: number,
  count: number,
  columns: number,
): number | null {
  if (count === 0) return null;
  const step: Record<string, number> = {
    ArrowLeft: -1,
    ArrowRight: 1,
    ArrowUp: -columns,
    ArrowDown: columns,
  };
  if (key === "Home") return 0;
  if (key === "End") return count - 1;
  const d = step[key];
  if (d === undefined) return null;
  const next = index + d;
  return next < 0 || next >= count ? index : next;
}

/**
 * The files of a gallery. One of them is selected; arrow keys, Home and End move the selection, as in a file
 * manager. More pages load in the browser, with the filters of the page.
 */
export function AssetGrid({
  shootId,
  page,
  query,
  gradients,
  emptyText,
  openBase,
  openSearch = "",
  initialSelected,
  canCollect = false,
  collectPreset,
  clientView = false,
}: {
  shootId: string;
  page: AssetPage;
  /** The query of the first page, without the cursor. */
  query: string;
  gradients?: Record<string, [string, string]>;
  emptyText: string;
  /** Where a file opens in the lightbox (Enter or a double click): this, the file's id, then `openSearch`. */
  openBase?: string;
  openSearch?: string;
  /** The file selected at first. */
  initialSelected?: string;
  /** The person may add files to collections. */
  canCollect?: boolean;
  /** For design checks: open the menu of this file at first, with this data. */
  collectPreset?: { assetId: string; collections: Collection[]; memberOf: string[] };
  /** The grid shows what clients marked: each file says what they chose, under its name. */
  clientView?: boolean;
}) {
  const t = useT();
  const { view } = useGalleryView();
  const [more, setMore] = useState<Asset[]>([]);
  const [cursor, setCursor] = useState(page.nextCursor ?? null);
  const [loading, setLoading] = useState(false);
  const [selected, setSelected] = useState<string | null>(initialSelected ?? null);
  const list = useRef<HTMLUListElement>(null);
  const [collecting, setCollecting] = useState<{
    assetId: string;
    tile: Box;
    preset?: { collections: Collection[]; memberOf: string[] };
  } | null>(null);

  // For design checks: the menu of one file is open from the start, with fixed data.
  useEffect(() => {
    if (!collectPreset) return;
    const el = list.current?.querySelector<HTMLElement>(`[data-asset="${collectPreset.assetId}"]`);
    if (!el) return;
    const { assetId, collections, memberOf } = collectPreset;
    setCollecting({ assetId, tile: el.getBoundingClientRect(), preset: { collections, memberOf } });
  }, [collectPreset]);

  // A new first page (other filter, or live news) starts the list again.
  useEffect(() => {
    // eslint-disable-next-line react-hooks/set-state-in-effect -- follows the page the server sent
    setMore([]);
    setCursor(page.nextCursor ?? null);
  }, [page]);

  const seen = new Set(page.items.map((a) => a.id));
  const assets = [...page.items, ...more.filter((a) => !seen.has(a.id))];
  const index = Math.max(
    0,
    assets.findIndex((a) => a.id === selected),
  );

  const columns = useCallback(() => {
    const el = list.current;
    if (!el) return 1;
    return Math.max(1, getComputedStyle(el).gridTemplateColumns.split(" ").filter(Boolean).length);
  }, []);

  const router = useRouter();
  const open = (id: string) => {
    if (openBase) router.push(`${openBase}${id}${openSearch}`);
  };

  const onKeyDown = (e: KeyboardEvent<HTMLUListElement>) => {
    if (e.key === "Enter" && selected) {
      e.preventDefault();
      open(selected);
      return;
    }
    const next = nextIndex(e.key, index, assets.length, columns());
    if (next === null) return;
    e.preventDefault();
    const target = assets[next];
    if (!target) return;
    setSelected(target.id);
    list.current?.querySelector<HTMLButtonElement>(`[data-asset="${target.id}"]`)?.focus();
  };

  const loadMore = async () => {
    if (!cursor) return;
    setLoading(true);
    try {
      const res = await fetch(
        `/v1/shoots/${shootId}/assets?${query}&cursor=${encodeURIComponent(cursor)}`,
      );
      if (res.ok) {
        const next = (await res.json()) as AssetPage;
        setMore((m) => [...m, ...next.items]);
        setCursor(next.nextCursor ?? null);
      }
    } finally {
      setLoading(false);
    }
  };

  if (assets.length === 0) return <p className={styles.empty}>{emptyText}</p>;
  return (
    <>
      <ul ref={list} className={styles.grid} aria-label={t("gallery.grid")} onKeyDown={onKeyDown}>
        {assets.map((asset, i) => (
          <AssetTile
            key={asset.id}
            t={t}
            asset={asset}
            view={view}
            selected={asset.id === selected}
            focusable={i === index}
            gradient={gradients?.[asset.id]}
            clientLine={
              clientView
                ? clientLine(
                    t,
                    (flag, count) => t(`gallery.client.${flag}`, { count }),
                    asset.review?.clients,
                  )
                : undefined
            }
            onSelect={() => setSelected(asset.id)}
            onOpen={() => open(asset.id)}
            onCollect={
              canCollect
                ? (tile) => {
                    const r = tile.getBoundingClientRect();
                    setSelected(asset.id);
                    setCollecting({ assetId: asset.id, tile: r });
                  }
                : undefined
            }
          />
        ))}
      </ul>
      {collecting ? (
        <AddToCollection
          key={collecting.assetId}
          assetId={collecting.assetId}
          tile={collecting.tile}
          preset={collecting.preset}
          onClose={() => setCollecting(null)}
        />
      ) : null}
      {cursor ? (
        <p className={styles.more}>
          <button type="button" className={styles.moreButton} onClick={loadMore} disabled={loading}>
            {t("gallery.more")}
          </button>
        </p>
      ) : null}
    </>
  );
}
