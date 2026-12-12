// SPDX-License-Identifier: AGPL-3.0-only
import type { Translate } from "@/i18n";
import { viewingText } from "@/lib/gallery";
import type { Badge } from "@/lib/shootCard";
import Link from "next/link";
import styles from "./GalleryHeader.module.css";

/** The bar above a gallery: back to the list, the shoot, who else is in it, and the main actions. */
export function GalleryHeader({
  t,
  name,
  badge,
  viewers,
}: {
  t: Translate;
  name: string;
  badge: Badge | null;
  viewers: string[];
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
        {/* Sync, sharing and delivery get their own screens. Until then the buttons say they are not ready. */}
        <button
          type="button"
          className={`${styles.button} ${styles.outline}`}
          aria-disabled="true"
          title={t("nav.unavailable")}
        >
          {t("gallery.sync")}
        </button>
        <button
          type="button"
          className={`${styles.button} ${styles.share}`}
          aria-disabled="true"
          title={t("nav.unavailable")}
        >
          {t("gallery.share")}
        </button>
        <button
          type="button"
          className={`${styles.button} ${styles.primary}`}
          aria-disabled="true"
          title={t("nav.unavailable")}
        >
          {t("gallery.download")}
        </button>
      </div>
    </header>
  );
}
