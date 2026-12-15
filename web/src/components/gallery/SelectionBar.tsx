// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import { useT } from "@/i18n/provider";
import styles from "./Files.module.css";

/** At most this many files go into one ZIP of a selection (the server's limit). */
export const MAX_SELECTION_DOWNLOAD = 100;

/** Screen 34: what can be done with the files picked in the grid. */
export function SelectionBar({
  shootId,
  ids,
  canCollect,
  canRemove,
  onCollect,
  onRemove,
  onClear,
}: {
  shootId: string;
  ids: string[];
  canCollect: boolean;
  canRemove: boolean;
  onCollect: (button: HTMLElement) => void;
  onRemove: () => void;
  onClear: () => void;
}) {
  const t = useT();
  const tooMany = ids.length > MAX_SELECTION_DOWNLOAD;
  return (
    <>
      <div className={styles.selectionBar} role="toolbar" aria-label={t("files.selection")}>
        <span className={styles.selectionCount} aria-live="polite">
          {t("files.selected", { count: ids.length })}
        </span>
        {canCollect ? (
          <button
            type="button"
            className={`${styles.barButton} ${styles.barCollect}`}
            onClick={(e) => onCollect(e.currentTarget)}
          >
            {t("collect.add")}
          </button>
        ) : null}
        {tooMany ? (
          <button
            type="button"
            className={`${styles.barButton} ${styles.barDownload}`}
            aria-disabled="true"
            title={t("files.downloadTooMany", { count: MAX_SELECTION_DOWNLOAD })}
          >
            {t("files.download")}
          </button>
        ) : (
          <a
            className={`${styles.barButton} ${styles.barDownload}`}
            href={`/v1/shoots/${shootId}/download?assets=${ids.join(",")}`}
            download
          >
            {t("files.download")}
          </a>
        )}
        {canRemove ? (
          <button
            type="button"
            className={`${styles.barButton} ${styles.barDanger}`}
            onClick={onRemove}
          >
            {t("files.remove")}
          </button>
        ) : null}
        <button type="button" className={styles.barClear} onClick={onClear}>
          {t("files.clear")}
        </button>
      </div>
      <p className={styles.selectHint}>{t("files.selectHint")}</p>
    </>
  );
}
