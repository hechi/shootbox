// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import { useT } from "@/i18n/provider";
import { useRouter } from "next/navigation";
import { useState, type FormEvent } from "react";
import styles from "./GuestJoin.module.css";

/** The first step on a share link: the client's name, and the password when the link has one (screen 12). */
export function GuestJoin({
  token,
  studioName,
  shootName,
  passwordRequired,
}: {
  token: string;
  studioName?: string | null;
  shootName: string;
  passwordRequired: boolean;
}) {
  const t = useT();
  const router = useRouter();
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const data = new FormData(e.currentTarget);
    setBusy(true);
    setError(null);
    try {
      const res = await fetch(`/s/${encodeURIComponent(token)}/session`, {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({
          displayName: String(data.get("name") ?? "").trim(),
          ...(passwordRequired ? { password: String(data.get("password") ?? "") } : {}),
        }),
      });
      if (res.ok) {
        // from "Someone else" the address still asks for a name: go to the gallery; else load it again
        if (new URLSearchParams(window.location.search).get("join") === "1") {
          router.replace(`/s/${encodeURIComponent(token)}`);
        } else {
          router.refresh();
        }
        return;
      }
      setError(
        res.status === 401
          ? t("join.wrongPassword")
          : res.status === 429
            ? t("join.limited")
            : t("join.failed"),
      );
    } catch {
      setError(t("join.failed"));
    }
    setBusy(false);
  }

  return (
    <main className={styles.page}>
      <form className={styles.card} onSubmit={submit}>
        {studioName ? <p className={styles.studio}>{studioName}</p> : null}
        <h1 className={styles.title}>{shootName}</h1>
        <p className={styles.text}>
          {studioName ? t("join.intro", { studio: studioName }) : t("join.introNoStudio")}
        </p>
        <input
          className={styles.input}
          name="name"
          placeholder={t("join.name")}
          aria-label={t("join.name")}
          autoComplete="name"
          required
          maxLength={80}
          autoFocus
        />
        {passwordRequired ? (
          <input
            className={styles.input}
            name="password"
            type="password"
            placeholder={t("join.password")}
            aria-label={t("join.password")}
            autoComplete="current-password"
            required
            maxLength={256}
          />
        ) : null}
        <p className={styles.error} role="alert">
          {error}
        </p>
        <button className={styles.button} type="submit" disabled={busy}>
          {t("join.open")}
        </button>
        <p className={styles.note}>{t("join.note")}</p>
      </form>
    </main>
  );
}
