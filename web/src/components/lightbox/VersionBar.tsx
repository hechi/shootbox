// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { Revision } from "@/api/types";
import { useT } from "@/i18n/provider";
import { latestReady } from "@/lib/versions";
import { useState } from "react";
import styles from "./Lightbox.module.css";

/**
 * A client's bar under the photo (screen 26): which version is on show, the way to the other versions, whether
 * this one is approved, and the button to approve the newest. An earlier version cannot be approved.
 */
export function VersionBar({
  api,
  assetId,
  revisions,
  viewed,
  onView,
  canApprove,
}: {
  api: string;
  assetId: string;
  /** The versions the client may see, newest first. */
  revisions: Revision[];
  /** The version on show: the newest one when null. */
  viewed: number | null;
  onView: (number: number | null) => void;
  canApprove: boolean;
}) {
  const t = useT();
  const [approvedNow, setApprovedNow] = useState<number[]>([]);
  const [failed, setFailed] = useState(false);
  const ready = revisions.filter((r) => r.state === "ready");
  const latest = latestReady(ready);
  if (!latest) return null;
  const current = ready.find((r) => r.number === viewed) ?? latest;
  const isLatest = current.number === latest.number;
  const approved = current.approved || approvedNow.includes(current.number);
  const pills = [...ready].sort((a, b) => a.number - b.number);

  const approve = async () => {
    setFailed(false);
    const res = await fetch(`${api}/assets/${assetId}/revisions/${current.number}/approve`, {
      method: "POST",
    }).catch(() => null);
    if (res?.ok) setApprovedNow((n) => [...n, current.number]);
    else setFailed(true);
  };

  const status = approved
    ? { text: t("client.versionApproved"), tone: styles.versionChipApproved }
    : !isLatest
      ? {
          text: t("client.versionReplaced", { number: latest.number }),
          tone: styles.versionChipOld,
        }
      : current.status === "changes-requested"
        ? { text: t("client.versionChanges"), tone: styles.versionChipWaiting }
        : { text: t("client.versionAwaiting"), tone: styles.versionChipWaiting };

  return (
    <div className={styles.versionBar} role="group" aria-label={t("client.versions")}>
      <span className={styles.versionName}>
        {t("client.versionOf", { current: current.number, total: latest.number })}
      </span>
      {pills.length > 1 ? (
        <span className={styles.pills}>
          {pills.map((r) => (
            <button
              key={r.number}
              type="button"
              className={`${styles.pill} ${r.number === current.number ? styles.pillOn : ""}`}
              aria-pressed={r.number === current.number}
              aria-label={t("client.showVersion", { number: r.number })}
              onClick={() => onView(r.number === latest.number ? null : r.number)}
            >
              {t("client.pill", { number: r.number })}
            </button>
          ))}
        </span>
      ) : null}
      <span className={`${styles.versionChip} ${status.tone}`} role="status">
        {status.text}
      </span>
      {failed ? <span className={styles.versionError}>{t("client.approveFailed")}</span> : null}
      {canApprove && isLatest ? (
        <button type="button" className={styles.approve} disabled={approved} onClick={approve}>
          {approved ? t("client.approved") : t("client.approve", { number: current.number })}
        </button>
      ) : null}
    </div>
  );
}
