// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import { useT } from "@/i18n/provider";
import { useRouter } from "next/navigation";
import { useState, type FormEvent } from "react";
import styles from "./LoginForm.module.css";

export function LoginForm() {
  const t = useT();
  const router = useRouter();
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const data = new FormData(event.currentTarget);
    setBusy(true);
    setError(null);
    try {
      const res = await fetch("/v1/auth/login", {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ email: data.get("email"), password: data.get("password") }),
      });
      if (res.ok) {
        router.replace("/");
        router.refresh();
        return;
      }
      setError(res.status === 429 ? t("login.limited") : t("login.failed"));
    } catch {
      setError(t("login.unreachable"));
    }
    setBusy(false);
  }

  return (
    <main className={styles.page}>
      <form className={styles.card} onSubmit={submit}>
        <div className={styles.brand}>
          <span className={styles.mark} aria-hidden="true">
            <span className={styles.dot} />
          </span>
          <span className={styles.word}>{t("app.name")}</span>
        </div>
        <h1 className={styles.title}>{t("login.title")}</h1>
        <label className={styles.label}>
          {t("login.email")}
          <input
            className={styles.input}
            name="email"
            type="email"
            autoComplete="username"
            required
            autoFocus
          />
        </label>
        <label className={styles.label}>
          {t("login.password")}
          <input
            className={styles.input}
            name="password"
            type="password"
            autoComplete="current-password"
            required
            maxLength={256}
          />
        </label>
        <p className={styles.error} role="alert">
          {error}
        </p>
        <button className={styles.button} type="submit" disabled={busy}>
          {t("login.submit")}
        </button>
      </form>
    </main>
  );
}
