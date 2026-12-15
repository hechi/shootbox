// SPDX-License-Identifier: AGPL-3.0-only
import { revisionQuery } from "@/lib/media";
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
  picked = false,
  focusable,
  gradient,
  onSelect,
  onOpen,
  onCollect,
  clientLine,
}: {
  t: Translate;
  asset: Asset;
  view: ViewSettings;
  selected: boolean;
  /** One of several files picked for the selection bar: it gets a check. */
  picked?: boolean;
  focusable: boolean;
  /** A fixed picture for design checks. */
  gradient?: [string, string];
  /** With the keys of a click (Shift, Cmd or Ctrl), or without them when the file only got the focus. */
  onSelect: (mods?: { shift: boolean; toggle: boolean }) => void;
  onOpen?: () => void;
  /** Opens the "add to collection" menu of this file, next to its picture. */
  onCollect?: (tile: HTMLElement) => void;
  /** What the clients chose on this file, in place of the stars, when the grid shows the clients' files. */
  clientLine?: string | null;
}) {
  const review = asset.review;
  const colors = review?.labels ?? [];
  const likes = review?.likes ?? 0;
  const comments = review?.comments ?? 0;
  const stars = review?.stars ?? 0;
  const ready = asset.state === "ready";
  const video = asset.kind === "video";
  const described = [
    asset.filename,
    colors.length ? colors.map((l) => t(`label.${l}`)).join(", ") : null,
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
    <li className={`${styles.cell} ${selected ? styles.cellSelected : ""}`}>
      <button
        type="button"
        className={`${styles.tile} ${selected ? styles.selected : ""}`}
        aria-pressed={selected}
        aria-label={described}
        tabIndex={focusable ? 0 : -1}
        data-asset={asset.id}
        onClick={(e) => onSelect({ shift: e.shiftKey, toggle: e.metaKey || e.ctrlKey })}
        onDoubleClick={onOpen}
        onFocus={() => onSelect()}
        style={
          gradient ? { background: `linear-gradient(${gradient[0]}, ${gradient[1]})` } : undefined
        }
      >
        {!gradient && ready ? (
          // eslint-disable-next-line @next/next/no-img-element -- the address is a redirect to a signed link
          <img
            className={styles.image}
            src={`/v1/assets/${asset.id}/renditions/thumb${revisionQuery(asset)}`}
            alt=""
            loading="lazy"
          />
        ) : null}
        {!gradient && !ready ? (
          <span className={styles.state}>
            {asset.state === "failed" ? t("gallery.failed") : t("gallery.processing")}
          </span>
        ) : null}
        {colors.length > 0 ? (
          <span className={styles.labels} aria-hidden="true">
            {colors.map((l) => (
              <span key={l} className={styles.label} style={{ background: `var(--label-${l})` }} />
            ))}
          </span>
        ) : null}
        <span className={styles.chips} aria-hidden="true">
          {video && asset.durationMs ? (
            <span className={styles.video}>▶&nbsp;&nbsp;{formatDuration(asset.durationMs)}</span>
          ) : null}
          {likes > 0 ? <span className={styles.likes}>♥ {likes}</span> : null}
        </span>
        {picked ? (
          <span className={styles.check} aria-hidden="true">
            ✓
          </span>
        ) : null}
        {comments > 0 ? (
          <span className={styles.comments} aria-hidden="true">
            {t.plural("gallery.comments", comments)}
          </span>
        ) : null}
      </button>
      {onCollect ? (
        <button
          type="button"
          className={styles.collect}
          aria-label={t("collect.button", { file: asset.filename })}
          onClick={(e) => {
            const tile = e.currentTarget.parentElement?.querySelector<HTMLElement>("[data-asset]");
            if (tile) onCollect(tile);
          }}
        >
          +
        </button>
      ) : null}
      {view.names || view.ratings ? (
        <div className={styles.caption} aria-hidden="true">
          <span className={styles.name}>{view.names ? asset.filename : null}</span>
          {view.ratings && clientLine !== undefined ? (
            clientLine ? (
              <span className={styles.clientLine}>{clientLine}</span>
            ) : null
          ) : view.ratings && stars > 0 ? (
            <span className={styles.stars}>{starsText(stars)}</span>
          ) : null}
        </div>
      ) : null}
    </li>
  );
}
