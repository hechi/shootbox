// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import { revisionQuery } from "@/lib/media";
import type { Asset, AssetPage } from "@/api/types";
import { useT } from "@/i18n/provider";
import { metaParts } from "@/lib/presentation";
import Link from "next/link";
import { useState } from "react";
import styles from "./Presentation.module.css";

/**
 * A shoot shown as a delivery (screen 09): the cover with the name of the shoot, then all photos in a wall of three
 * columns. A photo opens in the lightbox. Fixed pictures (`gradients`) are for design checks.
 */
export function Presentation({
  token,
  shootId,
  studioName,
  shootName,
  clientName,
  shootDate,
  coverAssetId,
  page,
  apiQuery,
  gradients,
  canDownload = false,
}: {
  token: string;
  shootId: string;
  studioName?: string | null;
  shootName: string;
  clientName?: string | null;
  shootDate?: string | null;
  coverAssetId?: string | null;
  page: AssetPage;
  apiQuery: string;
  gradients?: Record<string, [string, string]>;
  /** The link and the shoot allow downloads: the cover offers all files as one ZIP. */
  canDownload?: boolean;
}) {
  const t = useT();
  const [assets, setAssets] = useState<Asset[]>(page.items);
  const [cursor, setCursor] = useState(page.nextCursor ?? null);
  const [failed, setFailed] = useState(false);
  const [copied, setCopied] = useState(false);
  const counts = page.counts ?? {};
  const clips = counts.video ?? 0;
  const photos = Math.max(0, (counts.all ?? assets.length) - clips);
  const zip = `/g/v1/shoots/${shootId}/download`;
  const cover = coverAssetId ? (gradients?.[coverAssetId] ?? null) : null;

  const more = async () => {
    if (!cursor) return;
    setFailed(false);
    const res = await fetch(
      `/g/v1/shoots/${shootId}/assets?${apiQuery}&cursor=${encodeURIComponent(cursor)}`,
    ).catch(() => null);
    if (!res?.ok) {
      setFailed(true);
      return;
    }
    const next = (await res.json()) as AssetPage;
    setAssets((a) => [...a, ...next.items.filter((n) => !a.some((x) => x.id === n.id))]);
    setCursor(next.nextCursor ?? null);
  };

  const share = async () => {
    try {
      await navigator.clipboard.writeText(`${window.location.origin}/s/${token}`);
      setCopied(true);
      setTimeout(() => setCopied(false), 2500);
    } catch {
      // the address stays in the browser's bar
    }
  };

  return (
    <div className={styles.page}>
      <header
        className={styles.cover}
        style={cover ? { background: `linear-gradient(${cover[0]}, ${cover[1]})` } : undefined}
      >
        {coverAssetId && !gradients ? (
          // eslint-disable-next-line @next/next/no-img-element -- the address is a redirect to a signed link
          <img
            className={styles.coverImage}
            src={`/g/v1/assets/${coverAssetId}/renditions/preview`}
            alt=""
          />
        ) : null}
        {coverAssetId && !gradients ? <span className={styles.scrim} /> : null}
        <div className={styles.bar}>
          <span className={styles.studio}>{studioName}</span>
          <span className={styles.links}>
            <button type="button" className={styles.share} onClick={share}>
              {copied ? t("presentation.copied") : t("presentation.share")}
            </button>
            {canDownload ? (
              <a className={styles.share} href={zip} download>
                {t("presentation.download")}
              </a>
            ) : null}
          </span>
        </div>
        <div className={styles.titles}>
          <h1 className={styles.title}>{shootName}</h1>
          <p className={styles.meta}>
            {metaParts(t, { clientName, shootDate, photos, clips }).map((part, i) => (
              <span key={part}>
                {i > 0 ? <span className={styles.dot}>·</span> : null}
                {part}
              </span>
            ))}
          </p>
          <div className={styles.actions}>
            <a className={styles.view} href="#photos">
              {t("presentation.view")}
            </a>
            {canDownload ? (
              <a className={styles.downloadAll} href={zip} download>
                {t("presentation.downloadAll")}
              </a>
            ) : null}
          </div>
        </div>
      </header>

      <main id="photos" className={styles.wall} aria-label={t("presentation.gallery")}>
        {assets.map((a) => {
          const g = gradients?.[a.id];
          const ratio = a.width && a.height ? a.width / a.height : 3 / 2;
          return (
            <Link
              key={a.id}
              href={`/s/${token}/a/${a.id}`}
              className={styles.tile}
              style={{
                aspectRatio: String(ratio),
                background: g ? `linear-gradient(${g[0]}, ${g[1]})` : undefined,
              }}
              aria-label={a.filename}
            >
              {!g ? (
                // eslint-disable-next-line @next/next/no-img-element -- the address is a redirect to a signed link
                <img
                  src={`/g/v1/assets/${a.id}/renditions/preview${revisionQuery(a)}`}
                  alt=""
                  loading="lazy"
                />
              ) : null}
            </Link>
          );
        })}
      </main>
      {cursor ? (
        <div className={styles.more}>
          <button type="button" className={styles.moreButton} onClick={more}>
            {t("presentation.more")}
          </button>
          {failed ? (
            <p className={styles.failed} role="alert">
              {t("presentation.failed")}
            </p>
          ) : null}
        </div>
      ) : null}
    </div>
  );
}
