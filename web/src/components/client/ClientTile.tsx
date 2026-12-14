// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import { revisionQuery } from "@/lib/media";
import type { Asset, ColorLabel, ReviewTools } from "@/api/types";
import type { Translate } from "@/i18n";
import { toggled, trayLabels, type Marks } from "@/lib/clientGallery";
import { formatDuration } from "@/lib/gallery";
import type { KeyboardEvent } from "react";
import styles from "./ClientGallery.module.css";

/**
 * A photo of the client gallery. At rest it shows the client's label as a frame and a heart once liked. On hover or
 * focus the stars, the labels and the heart appear. With the photo focused, keys do the same (see `client.keys`).
 */
export function ClientTile({
  t,
  asset,
  marks,
  tools,
  focusable,
  showTools,
  gradient,
  describedBy,
  onMarks,
  onKeyDown,
  onFocus,
  onOpen,
}: {
  t: Translate;
  asset: Asset;
  marks: Marks;
  tools: ReviewTools;
  focusable: boolean;
  /** Show the tools without hover, for design checks. */
  showTools?: boolean;
  gradient?: [string, string];
  describedBy: string;
  onMarks: (change: Partial<Marks>) => void;
  onKeyDown: (e: KeyboardEvent<HTMLDivElement>) => void;
  onFocus: () => void;
  /** Opens the photo in the lightbox. */
  onOpen?: () => void;
}) {
  const video = asset.kind === "video";
  const colors = marks.labels;
  const frame = colors[0];
  const description = [
    asset.filename,
    marks.stars ? t.plural("gallery.stars", marks.stars) : null,
    colors.length ? colors.map((l) => t(`label.${l}`)).join(", ") : null,
    marks.liked ? t("client.like") : null,
    video && asset.durationMs
      ? t("gallery.video", { duration: formatDuration(asset.durationMs) })
      : null,
  ]
    .filter(Boolean)
    .join(", ");
  const setLabel = (l: ColorLabel) => onMarks({ labels: toggled(colors, l) });
  return (
    <li className={styles.cell}>
      <div
        className={`${styles.tile} ${showTools ? styles.force : ""}`}
        style={{
          ...(gradient ? { background: `linear-gradient(${gradient[0]}, ${gradient[1]})` } : {}),
          ...(frame ? { outlineColor: `var(--label-${frame})` } : {}),
        }}
        data-labeled={frame ? "" : undefined}
        data-asset={asset.id}
        role="group"
        tabIndex={focusable ? 0 : -1}
        aria-label={description}
        aria-describedby={describedBy}
        aria-keyshortcuts="0 1 2 3 4 5 H R Y G B P"
        onKeyDown={onKeyDown}
        onFocus={onFocus}
        onClick={(e) => {
          // the marks on the photo have their own buttons
          if ((e.target as HTMLElement).closest("button")) return;
          onOpen?.();
        }}
      >
        {!gradient ? (
          // eslint-disable-next-line @next/next/no-img-element -- the address is a redirect to a signed link
          <img
            className={styles.image}
            src={`/g/v1/assets/${asset.id}/renditions/thumb${revisionQuery(asset)}`}
            alt=""
            loading="lazy"
          />
        ) : null}
        {colors.length > 1 ? (
          // the frame has the first color; with several, each one has its dot
          <span className={styles.markDots} aria-hidden="true">
            {colors.map((l) => (
              <span
                key={l}
                className={styles.markDot}
                style={{ background: `var(--label-${l})` }}
              />
            ))}
          </span>
        ) : null}
        {video && asset.durationMs ? (
          <span className={styles.video} aria-hidden="true">
            ▶&nbsp;&nbsp;{formatDuration(asset.durationMs)}
          </span>
        ) : null}
        <div className={styles.tools}>
          {tools.stars !== false ? (
            <span className={styles.stars}>
              {[1, 2, 3, 4, 5].map((n) => (
                <button
                  key={n}
                  type="button"
                  tabIndex={-1}
                  className={styles.star}
                  aria-label={
                    n === marks.stars ? t("client.rateClear") : t("client.rate", { count: n })
                  }
                  aria-pressed={n <= marks.stars}
                  onClick={() => onMarks({ stars: n === marks.stars ? 0 : n })}
                >
                  {n <= marks.stars ? "★" : "☆"}
                </button>
              ))}
            </span>
          ) : null}
          {tools.colorLabels !== false ? (
            <span className={styles.labels}>
              {trayLabels.map((l) => (
                <button
                  key={l}
                  type="button"
                  tabIndex={-1}
                  className={`${styles.dot} ${colors.includes(l) ? styles.dotOn : ""}`}
                  style={{ background: `var(--label-${l})` }}
                  aria-label={t("client.label", { label: t(`label.${l}`) })}
                  aria-pressed={colors.includes(l)}
                  onClick={() => setLabel(l)}
                />
              ))}
            </span>
          ) : null}
        </div>
        {tools.likes !== false ? (
          <button
            type="button"
            tabIndex={-1}
            className={`${styles.heart} ${marks.liked ? styles.liked : ""}`}
            aria-label={marks.liked ? t("client.unlike") : t("client.like")}
            aria-pressed={marks.liked}
            onClick={() => onMarks({ liked: !marks.liked })}
          >
            {marks.liked ? "♥" : "♡"}
          </button>
        ) : null}
      </div>
    </li>
  );
}
