// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import { useT } from "@/i18n/provider";
import { nameList } from "@/lib/files";
import { runPool } from "@/lib/upload";
import { useEffect, useId, useRef, useState, type KeyboardEvent } from "react";
import styles from "./Files.module.css";

export type RemovableFile = { id: string; filename: string };

/**
 * Screen 35: asks before files are deleted for good, then deletes them one request each. Cancel has the focus, so
 * Enter does not remove anything by mistake. Files that could not be removed stay in the dialog.
 */
export function RemoveFiles({
  files: initial,
  onClose,
  onRemoved,
  api = "/v1",
}: {
  files: RemovableFile[];
  onClose: () => void;
  /** Called with the files that are gone; `all` is true when nothing is left to remove. */
  onRemoved: (ids: string[], all: boolean) => void;
  api?: string;
}) {
  const t = useT();
  const [files, setFiles] = useState(initial);
  const [busy, setBusy] = useState(false);
  const [failed, setFailed] = useState(0);
  const cancel = useRef<HTMLButtonElement>(null);
  const confirm = useRef<HTMLButtonElement>(null);
  const title = useId();
  const body = useId();

  useEffect(() => {
    cancel.current?.focus();
  }, []);

  const remove = async () => {
    if (busy) return;
    setBusy(true);
    setFailed(0);
    const gone: string[] = [];
    const left: RemovableFile[] = [];
    await runPool(files, 3, async (f) => {
      const res = await fetch(`${api}/assets/${f.id}`, { method: "DELETE" }).catch(() => null);
      // a file that is already gone is what the person wanted
      if (res && (res.ok || res.status === 404)) gone.push(f.id);
      else left.push(f);
    });
    setBusy(false);
    onRemoved(gone, left.length === 0);
    if (left.length > 0) {
      setFiles(files.filter((f) => left.includes(f)));
      setFailed(left.length);
    }
  };

  const onKeyDown = (e: KeyboardEvent) => {
    // the window's keys (the gallery's Escape, the lightbox's letters) are not for the dialog
    e.stopPropagation();
    if (e.key === "Escape" && !busy) {
      e.preventDefault();
      onClose();
    }
    if (e.key === "Tab") {
      // the focus stays on the two buttons
      e.preventDefault();
      (document.activeElement === cancel.current ? confirm : cancel).current?.focus();
    }
  };

  const names = files.map((f) => f.filename);
  return (
    <div className={styles.backdrop} onKeyDown={onKeyDown}>
      <div
        className={styles.dialog}
        role="alertdialog"
        aria-modal="true"
        aria-labelledby={title}
        aria-describedby={body}
      >
        <h2 id={title} className={styles.dialogTitle}>
          {t.plural("files.removeTitle", files.length)}
        </h2>
        <p id={body} className={styles.dialogBody}>
          {t.plural("files.removeBody", files.length, { names: nameList(t, names) })}
        </p>
        <p className={styles.warning}>{t("files.cannotUndo")}</p>
        {failed > 0 ? (
          <p className={styles.dialogError} role="alert">
            {t("files.removeFailed", { count: failed })}
          </p>
        ) : null}
        <div className={styles.dialogActions}>
          <button
            ref={cancel}
            type="button"
            className={styles.cancel}
            onClick={onClose}
            disabled={busy}
          >
            {t("files.cancel")}
          </button>
          <button
            ref={confirm}
            type="button"
            className={styles.confirm}
            onClick={remove}
            disabled={busy}
          >
            {busy ? t("files.removing") : t.plural("files.removeConfirm", files.length)}
          </button>
        </div>
      </div>
    </div>
  );
}
