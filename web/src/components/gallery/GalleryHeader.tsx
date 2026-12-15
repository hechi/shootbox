// SPDX-License-Identifier: AGPL-3.0-only
import type { Translate } from "@/i18n";
import { viewingText } from "@/lib/gallery";
import type { Badge } from "@/lib/shootCard";
import type { ReviewTools, ShareLink, ShootMode } from "@/api/types";
import { ShareButton } from "@/components/share/ShareDialog";
import { AddFilesButton } from "./AddFiles";
import Link from "next/link";
import styles from "./GalleryHeader.module.css";

/** The bar above a gallery: back to the list, the shoot, who else is in it, and the main actions. */
export function GalleryHeader({
  t,
  name,
  badge,
  viewers,
  shootId,
  mode,
  tools,
  sharePreset,
  shareView,
  shareEnd = false,
  hasFiles = true,
}: {
  t: Translate;
  name: string;
  badge: Badge | null;
  viewers: string[];
  shootId: string;
  mode: ShootMode;
  tools: ReviewTools;
  /** For design checks: open the share dialog with this link. */
  sharePreset?: ShareLink[];
  /** For design checks: the part of the share dialog to open. */
  shareView?: "people" | "link";
  shareEnd?: boolean;
  /** Without files there is nothing to download. */
  hasFiles?: boolean;
}) {
  const viewing = viewingText(t, viewers);
  return (
    <header className={styles.bar}>
      <Link href="/" className={styles.back}>
        {t("gallery.back")}
      </Link>
      <h1 className={styles.title}>{name}</h1>
      {badge ? (
        <span className={`${styles.badge} ${styles[badge]}`}>{t(`shoot.badge.${badge}`)}</span>
      ) : null}
      <p className={styles.viewers} aria-live="polite">
        {viewing ? (
          <>
            <span className={styles.dot} aria-hidden="true" />
            {viewing}
          </>
        ) : null}
      </p>
      <div className={styles.actions}>
        <AddFilesButton className={`${styles.button} ${styles.outline} ${styles.add}`} />
        {/* Sync gets its own screen. Until then the button says it is not ready. */}
        <button
          type="button"
          className={`${styles.button} ${styles.outline}`}
          aria-disabled="true"
          title={t("nav.unavailable")}
        >
          {t("gallery.sync")}
        </button>
        <ShareButton
          shootId={shootId}
          mode={mode}
          tools={tools}
          className={`${styles.button} ${styles.share}`}
          initialOpen={Boolean(sharePreset)}
          preset={sharePreset}
          initialView={shareView}
          endPreset={shareEnd}
        />
        {hasFiles ? (
          <a
            className={`${styles.button} ${styles.primary}`}
            href={`/v1/shoots/${shootId}/download`}
            download
          >
            {t("gallery.download")}
          </a>
        ) : (
          <button
            type="button"
            className={`${styles.button} ${styles.primary}`}
            aria-disabled="true"
            title={t("gallery.nothingToDownload")}
          >
            {t("gallery.download")}
          </button>
        )}
      </div>
    </header>
  );
}
