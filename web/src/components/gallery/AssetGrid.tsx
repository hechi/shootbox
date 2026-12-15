// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { Asset, AssetPage, Collection } from "@/api/types";
import { AddToCollection } from "@/components/collections/AddToCollection";
import type { Box } from "@/lib/collections";
import { pickAfterClick, type Picked } from "@/lib/files";
import { useT } from "@/i18n/provider";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useRef, useState, type KeyboardEvent } from "react";
import { clientLine } from "@/lib/gallery";
import styles from "./AssetGrid.module.css";
import { AssetTile } from "./AssetTile";
import { useGalleryView } from "./GalleryView";
import { RemoveFiles, type RemovableFile } from "./RemoveFiles";
import { SelectionBar } from "./SelectionBar";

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
 * manager. Shift or Cmd click picks several for the selection bar (screen 34), Escape lets them go. More pages
 * load in the browser, with the filters of the page.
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
  canRemove = false,
  initialPicked,
  removePreset = false,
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
  /** The person may remove files. */
  canRemove?: boolean;
  /** For design checks: these files are picked at first (screen 34). */
  initialPicked?: string[];
  /** For design checks: the question before removing the picked files is open (screen 35). */
  removePreset?: boolean;
}) {
  const t = useT();
  const { view } = useGalleryView();
  const [more, setMore] = useState<Asset[]>([]);
  const [cursor, setCursor] = useState(page.nextCursor ?? null);
  const [loading, setLoading] = useState(false);
  const [selected, setSelected] = useState<string | null>(initialSelected ?? null);
  const [picked, setPicked] = useState<Picked>({ ids: initialPicked ?? [], anchor: null });
  /**
   * The file chosen last by a click or a key. A press focuses a file before its click arrives, so `selected` is
   * already the clicked file then; the first Cmd click keeps this one instead.
   */
  const chosen = useRef<string | null>(initialSelected ?? null);
  /** Files removed here, left out until the page the server sends no longer has them. */
  const [gone, setGone] = useState<ReadonlySet<string>>(new Set());
  const list = useRef<HTMLUListElement>(null);
  const [collecting, setCollecting] = useState<{
    assetIds: string[];
    tile: Box;
    preset?: { collections: Collection[]; memberOf: string[] };
  } | null>(null);
  // for design checks the question may be open from the start
  const [removing, setRemoving] = useState<RemovableFile[] | null>(() =>
    removePreset && initialPicked
      ? page.items
          .filter((a) => initialPicked.includes(a.id))
          .map((a) => ({ id: a.id, filename: a.filename }))
      : null,
  );

  // For design checks: the menu of one file is open from the start, with fixed data.
  useEffect(() => {
    if (!collectPreset) return;
    const el = list.current?.querySelector<HTMLElement>(`[data-asset="${collectPreset.assetId}"]`);
    if (!el) return;
    const { assetId, collections, memberOf } = collectPreset;
    setCollecting({
      assetIds: [assetId],
      tile: el.getBoundingClientRect(),
      preset: { collections, memberOf },
    });
  }, [collectPreset]);

  // A new first page (other filter, or live news) starts the list again.
  useEffect(() => {
    // eslint-disable-next-line react-hooks/set-state-in-effect -- follows the page the server sent
    setMore([]);
    setCursor(page.nextCursor ?? null);
  }, [page]);

  const seen = new Set(page.items.map((a) => a.id));
  const assets = [...page.items, ...more.filter((a) => !seen.has(a.id))].filter(
    (a) => !gone.has(a.id),
  );
  const order = assets.map((a) => a.id);
  const pickedIds = picked.ids.filter((id) => order.includes(id));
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

  const filesOf = (ids: string[]): RemovableFile[] =>
    ids.flatMap((id) => {
      const a = assets.find((x) => x.id === id);
      return a ? [{ id, filename: a.filename }] : [];
    });

  // Escape lets the picked files go, unless a menu or the dialog is open: those close first.
  const picking = pickedIds.length > 0 && !removing && !collecting;
  useEffect(() => {
    if (!picking) return;
    const key = (e: globalThis.KeyboardEvent) => {
      if (e.key === "Escape") setPicked({ ids: [], anchor: null });
    };
    window.addEventListener("keydown", key);
    return () => window.removeEventListener("keydown", key);
  }, [picking]);

  const removed = (ids: string[], all: boolean) => {
    setGone((g) => new Set([...g, ...ids]));
    setPicked((p) => ({ ids: p.ids.filter((id) => !ids.includes(id)), anchor: null }));
    if (all) setRemoving(null);
    router.refresh();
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
    chosen.current = target.id;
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
            selected={asset.id === selected || pickedIds.includes(asset.id)}
            picked={pickedIds.includes(asset.id)}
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
            onSelect={(mods) => {
              if (mods) {
                const before = chosen.current;
                setPicked((p) => pickAfterClick(order, p, before, asset.id, mods));
                chosen.current = asset.id;
              }
              setSelected(asset.id);
            }}
            onOpen={() => open(asset.id)}
            onCollect={
              canCollect && pickedIds.length === 0
                ? (tile) => {
                    const r = tile.getBoundingClientRect();
                    setSelected(asset.id);
                    setCollecting({ assetIds: [asset.id], tile: r });
                  }
                : undefined
            }
          />
        ))}
      </ul>
      {collecting ? (
        <AddToCollection
          key={collecting.assetIds.join(",")}
          assetIds={collecting.assetIds}
          tile={collecting.tile}
          preset={collecting.preset}
          onClose={() => setCollecting(null)}
        />
      ) : null}
      {pickedIds.length > 0 ? (
        <SelectionBar
          shootId={shootId}
          ids={pickedIds}
          canCollect={canCollect}
          canRemove={canRemove}
          onCollect={(button) =>
            setCollecting({ assetIds: pickedIds, tile: button.getBoundingClientRect() })
          }
          onRemove={() => setRemoving(filesOf(pickedIds))}
          onClear={() => setPicked({ ids: [], anchor: null })}
        />
      ) : null}
      {removing && removing.length > 0 ? (
        <RemoveFiles files={removing} onClose={() => setRemoving(null)} onRemoved={removed} />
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
