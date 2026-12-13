// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import { useT } from "@/i18n/provider";
import { useRouter } from "next/navigation";
import { useEffect, useState, type ReactNode } from "react";
import styles from "./GuestJoin.module.css";

/**
 * A client who is signed in opens the link as their account: no name to give. The session is made here, and the page
 * reloads into the gallery. When that fails, `fallback` (the form for a name) takes over.
 */
export function AutoJoin({ token, fallback }: { token: string; fallback: ReactNode }) {
  const t = useT();
  const router = useRouter();
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    let alive = true;
    fetch(`/s/${encodeURIComponent(token)}/session`, {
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
