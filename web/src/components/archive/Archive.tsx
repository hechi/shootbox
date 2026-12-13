// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { Shoot, ShootPage } from "@/api/types";
import { useT } from "@/i18n/provider";
import { archiveLine, mayArchive, restoredStatus } from "@/lib/archive";
import { coverUrl } from "@/lib/shootCard";
import type { Role } from "@/api/types";
import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";
import styles from "./Archive.module.css";

/** Screen 22: the shoots that are closed, with a way back and a way to delete their files. */
export function Archive({
  page,
  role,
  gradients,
}: {
  page: ShootPage;
  role: Role | undefined;
  /** Fixed covers for design checks. */
  gradients?: Record<string, string>;
}) {
  const t = useT();
  const router = useRouter();
  const [items, setItems] = useState<Shoot[]>(page.items);
  const [cursor, setCursor] = useState(page.nextCursor ?? null);
  const [asking, setAsking] = useState<string | null>(null);
  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState(false);
  const may = mayArchive(role);

  useEffect(() => {
    /* eslint-disable react-hooks/set-state-in-effect -- follows the page the server sent */
    setItems(page.items);
    setCursor(page.nextCursor ?? null);
    /* eslint-enable react-hooks/set-state-in-effect */
  }, [page]);

  const act = async (shoot: Shoot, request: () => Promise<Response>) => {
    if (busy) return;
    setBusy(shoot.id);
    setError(false);
    const res = await request().catch(() => null);
    setBusy(null);
    if (!res?.ok) return setError(true);
    setItems((list) => list.filter((s) => s.id !== shoot.id));
    setAsking(null);
    router.refresh();
  };

  const restore = (s: Shoot) =>
    act(s, () =>
      fetch(`/v1/shoots/${s.id}`, {
        method: "PATCH",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ status: restoredStatus(s.mode) }),
      }),
    );

  const purge = (s: Shoot) =>
    act(s, () => fetch(`/v1/shoots/${s.id}?purge=true`, { method: "DELETE" }));

  const more = async () => {
    if (!cursor) return;
    const res = await fetch(
      `/v1/shoots?status=archived&cursor=${encodeURIComponent(cursor)}`,
    ).catch(() => null);
    if (!res?.ok) return setError(true);
    const next = (await res.json()) as ShootPage;
    setItems((list) => [...list, ...next.items.filter((n) => !list.some((x) => x.id === n.id))]);
    setCursor(next.nextCursor ?? null);
  };

  return (
    <>
      <h1 className={styles.title}>{t("archive.title")}</h1>
      <p className={styles.subtitle}>{t("archive.subtitle")}</p>
      {error ? (
        <p className={styles.problem} role="alert">
          {t("archive.failed")}
        </p>
      ) : null}
      {items.length === 0 ? (
        <p className={styles.empty}>{t("archive.empty")}</p>
      ) : (
        <ol className={styles.list}>
          {items.map((s) => {
            const cover = coverUrl(s);
            const gradient = gradients?.[s.id];
            return (
              <li key={s.id} className={styles.entry}>
                <span
                  className={styles.cover}
                  style={gradient ? { background: gradient } : undefined}
                >
                  {!gradient && cover ? (
                    // eslint-disable-next-line @next/next/no-img-element -- the address is a redirect to a signed link
                    <img src={cover} alt="" loading="lazy" className={styles.image} />
                  ) : null}
                </span>
                <span className={styles.text}>
                  <span className={styles.what}>{s.name}</span>
                  <span className={styles.context}>{archiveLine(t, s)}</span>
                </span>
                {asking === s.id ? (
                  <span className={styles.confirm} role="group" aria-label={t("archive.delete")}>
                    <span className={styles.confirmText}>
                      {t("archive.confirmDelete", { name: s.name })}
                    </span>
                    <button
                      type="button"
                      className={styles.danger}
                      disabled={busy === s.id}
                      onClick={() => purge(s)}
                    >
                      {t("archive.confirmDeleteYes")}
                    </button>
                    <button
                      type="button"
                      className={styles.secondary}
                      onClick={() => setAsking(null)}
                    >
                      {t("archive.cancel")}
                    </button>
                  </span>
                ) : may ? (
                  <span className={styles.actions}>
                    <button
                      type="button"
                      className={styles.secondary}
                      disabled={busy === s.id}
                      onClick={() => restore(s)}
                      aria-label={`${t("archive.restore")}: ${s.name}`}
                    >
                      {t("archive.restore")}
                    </button>
                    <button
                      type="button"
                      className={`${styles.secondary} ${styles.red}`}
                      onClick={() => setAsking(s.id)}
                      aria-label={`${t("archive.delete")}: ${s.name}`}
                    >
                      {t("archive.delete")}
                    </button>
                  </span>
                ) : null}
              </li>
            );
          })}
        </ol>
      )}
      {cursor ? (
        <p className={styles.moreRow}>
          <button type="button" className={styles.more} onClick={more}>
            {t("archive.more")}
          </button>
        </p>
      ) : null}
      <p className={styles.note}>{t("archive.note")}</p>
    </>
  );
}
