// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import { useT } from "@/i18n/provider";
import { useRouter } from "next/navigation";
import { useEffect, useState, type ReactNode } from "react";
import styles from "./GuestJoin.module.css";

/**
 * Somebody joined this link in this browser before, but the session in use is not theirs (another link was opened
 * since): the first of them whose session is still good goes on. When none is, `fallback` (the name page) shows.
 */
export function AutoSwitch({ token, fallback }: { token: string; fallback: ReactNode }) {
  const t = useT();
  const router = useRouter();
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    let alive = true;
    fetch(`/s/${encodeURIComponent(token)}/people/switch`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: "{}",
    })
      .then((res) => {
        if (!alive) return;
        if (res.ok) router.refresh();
        else setFailed(true);
      })
      .catch(() => alive && setFailed(true));
    return () => {
      alive = false;
    };
  }, [token, router]);

  if (failed) return fallback;
  return (
    <main className={styles.page}>
      <p role="status" className={styles.text}>
        {t("join.opening")}
      </p>
    </main>
  );
}
