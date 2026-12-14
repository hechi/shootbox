// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { Asset, AssetCounts, AssetPage, ColorLabel, ReviewTools } from "@/api/types";
import { useT } from "@/i18n/provider";
import {
  applyMarks,
  clientFilters,
  clientHref,
  keyAction,
  marksOf,
  menuLabels,
  toggled,
  type Marks,
} from "@/lib/clientGallery";
import { countFor, filterKey, sameFilter, type GalleryFilter } from "@/lib/gallery";
import { useRouter } from "next/navigation";
import { nextIndex } from "@/components/gallery/AssetGrid";
import Link from "next/link";
import { useEffect, useId, useRef, useState, type KeyboardEvent } from "react";
import styles from "./ClientGallery.module.css";
import { ClientTile } from "./ClientTile";

type SendState = "idle" | "sending" | "sent" | "failed";

const pillClass: Record<string, string | undefined> = {
  liked: styles.likedPill,
  stars: styles.starsPill,
  video: styles.videoPill,
};

const labelKeys: Record<string, ColorLabel> = {
  r: "red",
  y: "yellow",
  g: "green",
  b: "blue",
  p: "purple",
};

/** The client's view of a shoot (screen 07): filters, the photos with their marks, and Send selection. */
export function ClientGallery({
  token,
  shootId,
  studioName,
  tools,
  filter,
  page,
  apiQuery,
  gradients,
  showToolsOn,
}: {
  token: string;
  shootId: string;
  studioName?: string | null;
  tools: ReviewTools;
  filter: GalleryFilter;
  page: AssetPage;
  apiQuery: string;
  gradients?: Record<string, [string, string]>;
  /** For design checks: a photo that shows its tools as if hovered. */
  showToolsOn?: string;
}) {
  const t = useT();
  const router = useRouter();
  const keysId = useId();
  const [assets, setAssets] = useState<Asset[]>(page.items);
  const [marks, setMarks] = useState<Record<string, Marks>>(() =>
    Object.fromEntries(page.items.map((a) => [a.id, marksOf(a.review)])),
  );
  const [counts, setCounts] = useState<AssetCounts>(page.counts ?? {});
  const [cursor, setCursor] = useState(page.nextCursor ?? null);
  const [focused, setFocused] = useState(0);
  const [send, setSend] = useState<SendState>("idle");
  const [error, setError] = useState<string | null>(null);
  const grid = useRef<HTMLUListElement>(null);

  // another filter: the server sent another first page
  useEffect(() => {
    /* eslint-disable react-hooks/set-state-in-effect -- follows the page the server sent */
    setAssets(page.items);
    setMarks(Object.fromEntries(page.items.map((a) => [a.id, marksOf(a.review)])));
    setCounts(page.counts ?? {});
    setCursor(page.nextCursor ?? null);
    /* eslint-enable react-hooks/set-state-in-effect */
  }, [page]);

  const change = async (asset: Asset, patch: Partial<Marks>) => {
    const before = marks[asset.id] ?? marksOf(undefined);
    const after = { ...before, ...patch };
    setMarks((m) => ({ ...m, [asset.id]: after }));
    setCounts((c) => applyMarks(c, before, after));
    setSend((s) => (s === "sent" ? "idle" : s));
    setError(null);
    const call = (path: string, body: object) =>
      fetch(`/g/v1/assets/${asset.id}/${path}`, {
        method: "PUT",
        headers: { "content-type": "application/json" },
        body: JSON.stringify(body),
      });
    const calls: Promise<Response>[] = [];
    if (patch.stars !== undefined) calls.push(call("rating", { stars: patch.stars }));
    if (patch.labels !== undefined) calls.push(call("labels", { labels: patch.labels }));
    if (patch.liked !== undefined) calls.push(call("like", { liked: patch.liked }));
    const ok = await Promise.all(calls)
      .then((rs) => rs.every((r) => r.ok))
      .catch(() => false);
    if (!ok) {
      // take the change back, so the photo shows what the server has
      setMarks((m) => ({ ...m, [asset.id]: before }));
      setCounts((c) => applyMarks(c, after, before));
      setError(t("client.markFailed"));
    }
  };

  const focusAt = (i: number) => {
    const target = assets[i];
    if (!target) return;
    setFocused(i);
    grid.current?.querySelector<HTMLElement>(`[data-asset="${target.id}"]`)?.focus();
  };

  const onKeyDown = (asset: Asset, i: number) => (e: KeyboardEvent<HTMLDivElement>) => {
    if (e.target !== e.currentTarget || e.altKey || e.ctrlKey || e.metaKey) return;
    const columns = grid.current
      ? Math.max(
          1,
          getComputedStyle(grid.current).gridTemplateColumns.split(" ").filter(Boolean).length,
        )
      : 1;
    if (e.key === "Enter") {
      e.preventDefault();
      router.push(
        `/s/${token}/a/${asset.id}${filter.kind === "all" ? "" : `?f=${filterKey(filter)}`}`,
      );
      return;
    }
    const next = nextIndex(e.key, i, assets.length, columns);
    if (next !== null) {
      e.preventDefault();
      focusAt(next);
      return;
    }
    const current = marks[asset.id] ?? marksOf(undefined);
    const action = keyAction(e.key);
    const label = labelKeys[e.key.toLowerCase()];
    if (action && "stars" in action && tools.stars !== false)
      change(asset, { stars: action.stars });
    else if (action && "like" in action && tools.likes !== false)
      change(asset, { liked: !current.liked });
    else if (label && tools.colorLabels !== false)
      change(asset, { labels: toggled(current.labels, label) });
    else return;
    e.preventDefault();
  };

  const loadMore = async () => {
    if (!cursor) return;
    const res = await fetch(
      `/g/v1/shoots/${shootId}/assets?${apiQuery}&cursor=${encodeURIComponent(cursor)}`,
    );
    if (!res.ok) return;
    const next = (await res.json()) as AssetPage;
    setAssets((a) => [...a, ...next.items.filter((n) => !a.some((x) => x.id === n.id))]);
    setMarks((m) => ({
      ...Object.fromEntries(next.items.map((a) => [a.id, marksOf(a.review)])),
      ...m,
    }));
    setCursor(next.nextCursor ?? null);
  };

  const sendSelection = async () => {
    setSend("sending");
    const res = await fetch(`/g/v1/shoots/${shootId}/selection:send`, { method: "POST" }).catch(
      () => null,
    );
    setSend(res?.ok ? "sent" : "failed");
  };

  const selected = counts.marked ?? 0;
  const filtered = filter.kind !== "all";
  const status =
    error ??
    (send === "sent"
      ? studioName
        ? t("client.sent", { studio: studioName })
        : t("client.sentNoStudio")
      : send === "failed"
        ? t("client.sendFailed")
        : null);

  return (
    <main className={styles.page}>
      <div className={styles.top}>
        <div className={styles.titles}>
          <h1 className={styles.title}>{t("client.title")}</h1>
          <p className={styles.intro}>{t("client.intro")}</p>
        </div>
        <nav className={styles.pills} aria-label={t("client.filter.label")}>
          {clientFilters.map((f) =>
            f.kind === "labels" ? (
              <LabelMenu key="labels" token={token} filter={filter} counts={counts} />
            ) : (
              <Link
                key={f.kind}
                href={clientHref(token, f)}
                className={`${styles.pill} ${pillClass[f.kind] ?? ""} ${sameFilter(f, filter) ? styles.pillOn : ""}`}
                aria-current={sameFilter(f, filter) ? "true" : undefined}
              >
                {f.kind === "all"
                  ? t("client.filter.all", { count: countFor(f, counts) })
                  : f.kind === "stars"
                    ? t("client.filter.stars", { count: countFor(f, counts) })
                    : f.kind === "video"
                      ? t("client.filter.video", { count: countFor(f, counts) })
                      : t("client.filter.liked")}
              </Link>
            ),
          )}
        </nav>
      </div>

      <p id={keysId} className={styles.hidden}>
        {t("client.keys")}
      </p>
      {assets.length > 0 ? (
        <ul ref={grid} className={styles.grid}>
          {assets.map((asset, i) => (
            <ClientTile
              key={asset.id}
              t={t}
              asset={asset}
              marks={marks[asset.id] ?? marksOf(undefined)}
              tools={tools}
              focusable={i === focused}
              showTools={asset.id === showToolsOn}
              gradient={gradients?.[asset.id]}
              describedBy={keysId}
              onMarks={(patch) => change(asset, patch)}
              onKeyDown={onKeyDown(asset, i)}
              onFocus={() => setFocused(i)}
              onOpen={() =>
                router.push(
                  `/s/${token}/a/${asset.id}${filter.kind === "all" ? "" : `?f=${filterKey(filter)}`}`,
                )
              }
            />
          ))}
        </ul>
      ) : (
        <p className={styles.empty}>{t(filtered ? "client.none" : "client.empty")}</p>
      )}
      {cursor ? (
        <p className={styles.more}>
          <button type="button" className={styles.moreButton} onClick={loadMore}>
            {t("client.more")}
          </button>
        </p>
      ) : null}

      <div className={styles.dock}>
        <p className={styles.status} role="status">
          {status}
        </p>
        <div className={styles.bar}>
          <span className={styles.count}>{t.plural("client.selected", selected)}</span>
          <button
            type="button"
            className={styles.send}
            aria-label={send === "sending" ? t("client.sending") : t("client.send")}
            onClick={sendSelection}
            disabled={selected === 0 || send === "sending"}
          >
            {send === "sending" ? (
              t("client.sending")
            ) : (
              <>
                <span className={styles.longSend}>{t("client.send")}</span>
                <span className={styles.shortSend} aria-hidden="true">
                  {t("client.sendShort")}
                </span>
              </>
            )}
          </button>
        </div>
      </div>
    </main>
  );
}

function LabelMenu({
  token,
  filter,
  counts,
}: {
  token: string;
  filter: GalleryFilter;
  counts: AssetCounts;
}) {
  const t = useT();
  const active = filter.kind === "labels" || filter.kind === "label";
  const options: GalleryFilter[] = [
    { kind: "labels" },
    ...menuLabels.map((label) => ({ kind: "label" as const, labels: [label] })),
  ];
  return (
    <details className={styles.menu}>
      <summary className={`${styles.pill} ${active ? styles.pillOn : ""}`}>
        {t("client.filter.labels")}
      </summary>
      <ul className={styles.menuList}>
        {options.map((o) => (
          <li key={o.kind === "label" ? o.labels.join() : o.kind}>
            <Link
              href={clientHref(token, o)}
              className={styles.menuItem}
              aria-current={sameFilter(o, filter) ? "true" : undefined}
            >
              {o.kind === "label" ? (
                <span
                  className={styles.menuDot}
                  style={{ background: `var(--label-${o.labels[0]})` }}
                  aria-hidden="true"
                />
              ) : null}
              <span>
                {o.kind === "label" ? t(`label.${o.labels[0]!}`) : t("client.filter.anyLabel")}
              </span>
              <span className={styles.menuCount}>{countFor(o, counts)}</span>
            </Link>
          </li>
        ))}
      </ul>
    </details>
  );
}
