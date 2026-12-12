// SPDX-License-Identifier: AGPL-3.0-only
import type { Asset } from "@/api/types";
import type { Translate } from "@/i18n";
import { formatDuration, starsText } from "@/lib/gallery";
import type { ViewSettings } from "./GalleryView";
import styles from "./AssetGrid.module.css";

/** One file in the grid. Marks sit on the picture's edges; the name and the stars go below it. */
export function AssetTile({
  t,
  asset,
  view,
  selected,
  focusable,
  gradient,
  onSelect,
  onOpen,
}: {
  t: Translate;
  asset: Asset;
  view: ViewSettings;
  selected: boolean;
  focusable: boolean;
  /** A fixed picture for design checks. */
  gradient?: [string, string];
  onSelect: () => void;
  onOpen?: () => void;
}) {
  const review = asset.review;
  const label = review?.label ?? null;
  const likes = review?.likes ?? 0;
  const comments = review?.comments ?? 0;
  const stars = review?.stars ?? 0;
  const ready = asset.state === "ready";
  const video = asset.kind === "video";
  const described = [
    asset.filename,
    label ? t(`label.${label}`) : null,
    stars ? t.plural("gallery.stars", Math.round(stars)) : null,
    likes ? t.plural("gallery.likes", likes) : null,
    comments ? t.plural("gallery.comments", comments) : null,
    video && asset.durationMs
      ? t("gallery.video", { duration: formatDuration(asset.durationMs) })
      : null,
  ]
    .filter(Boolean)
    .join(", ");
  return (
    <li className={styles.cell}>
      <button
        type="button"
        className={`${styles.tile} ${selected ? styles.selected : ""}`}
        aria-pressed={selected}
        aria-label={described}
        tabIndex={focusable ? 0 : -1}
        data-asset={asset.id}
        onClick={onSelect}
        onDoubleClick={onOpen}
        onFocus={onSelect}
        style={
          gradient ? { background: `linear-gradient(${gradient[0]}, ${gradient[1]})` } : undefined
        }
      >
        {!gradient && ready ? (
          // eslint-disable-next-line @next/next/no-img-element -- the address is a redirect to a signed link
          <img
            className={styles.image}
            src={`/v1/assets/${asset.id}/renditions/thumb`}
            alt=""
            loading="lazy"
          />
        ) : null}
        {!gradient && !ready ? (
          <span className={styles.state}>
            {asset.state === "failed" ? t("gallery.failed") : t("gallery.processing")}
          </span>
        ) : null}
        {label ? (
          <span
            className={styles.label}
            style={{ background: `var(--label-${label})` }}
            aria-hidden="true"
          />
        ) : null}
        <span className={styles.chips} aria-hidden="true">
          {video && asset.durationMs ? (
            <span className={styles.video}>▶&nbsp;&nbsp;{formatDuration(asset.durationMs)}</span>
          ) : null}
          {likes > 0 ? <span className={styles.likes}>♥ {likes}</span> : null}
        </span>
        {comments > 0 ? (
          <span className={styles.comments} aria-hidden="true">
            {t.plural("gallery.comments", comments)}
          </span>
        ) : null}
      </button>
      {view.names || view.ratings ? (
        <div className={styles.caption} aria-hidden="true">
          <span className={styles.name}>{view.names ? asset.filename : null}</span>
          {view.ratings && stars > 0 ? (
            <span className={styles.stars}>{starsText(stars)}</span>
          ) : null}
        </div>
      ) : null}
    </li>
  );
}
