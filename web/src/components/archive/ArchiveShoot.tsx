// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import { useT } from "@/i18n/provider";
import { useRouter } from "next/navigation";
import { useState } from "react";
import styles from "./Archive.module.css";

/** The quiet button of a gallery that closes the shoot to clients, after a confirmation. */
export function ArchiveShoot({ shootId }: { shootId: string }) {
  const t = useT();
  const router = useRouter();
  const [asking, setAsking] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState(false);

  const archive = async () => {
    if (busy) return;
    setBusy(true);
    setError(false);
    const res = await fetch(`/v1/shoots/${shootId}`, { method: "DELETE" }).catch(() => null);
    setBusy(false);
    if (!res?.ok) return setError(true);
    router.push("/archive");
  };

  if (!asking) {
    return (
      <button type="button" className={styles.quiet} onClick={() => setAsking(true)}>
        {t("archive.shoot")}
      </button>
    );
  }
  return (
    <div className={styles.ask} role="group" aria-label={t("archive.shoot")}>
      <p className={styles.askText}>{t("archive.confirmShoot")}</p>
      {error ? (
        <p className={styles.problem} role="alert">
          {t("archive.failed")}
        </p>
      ) : null}
      <span className={styles.askButtons}>
        <button type="button" className={styles.yes} disabled={busy} onClick={archive}>
          {t("archive.confirmShootYes")}
        </button>
        <button type="button" className={styles.no} onClick={() => setAsking(false)}>
          {t("archive.cancel")}
        </button>
      </span>
    </div>
  );
}
