// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { TeamInvitationInfo } from "@/api/types";
import { useT } from "@/i18n/provider";
import { useState, type FormEvent } from "react";
import styles from "../client/GuestJoin.module.css";

const MIN_PASSWORD = 12;

/** The page an invitation to the team opens: make an account and start working. */
export function TeamJoin({ token, info }: { token: string; info: TeamInvitationInfo }) {
  const t = useT();
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const data = new FormData(e.currentTarget);
    const name = String(data.get("name") ?? "").trim();
    const password = String(data.get("password") ?? "");
    setError(null);
    if (!name) return setError(t("invite.nameNeeded"));
    if (password.length < MIN_PASSWORD) return setError(t("invite.tooShort"));
    setBusy(true);
    try {
      const res = await fetch(`/v1/team-invitations/${encodeURIComponent(token)}/accept`, {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ displayName: name, password }),
      });
      if (res.ok) {
        // a full page load, so that every page starts with the new session
        // eslint-disable-next-line @next/next/no-location-assign-relative-destination -- a full load, so every page starts with the new session
        window.location.assign("/");
        return;
      }
      setError(
        t(
          res.status === 429
            ? "invite.limited"
            : res.status === 409
              ? "join.team.taken"
              : res.status === 410
                ? "invite.goneText"
                : "invite.failed",
        ),
      );
    } catch {
      setError(t("invite.failed"));
    } finally {
      setBusy(false);
    }
  }

  return (
    <main className={styles.page}>
      <form className={styles.card} onSubmit={submit}>
        {info.studioName ? <p className={styles.studio}>{info.studioName}</p> : null}
        <h1 className={styles.title}>{t("team.title")}</h1>
        <p className={styles.text}>
          {t("join.team.intro", {
            inviter: info.invitedBy ?? info.studioName ?? "",
            role: t(`role.${info.role}`),
          })}
        </p>
        <input
          className={styles.input}
          name="name"
          placeholder={t("invite.name")}
          aria-label={t("invite.name")}
          autoComplete="name"
          required
          maxLength={80}
          autoFocus
        />
        <input
          className={styles.input}
          name="password"
          type="password"
          placeholder={t("invite.password")}
          aria-label={t("invite.password")}
          autoComplete="new-password"
          required
          maxLength={256}
        />
        <p className={styles.error} role="alert">
          {error}
        </p>
        <button className={styles.button} type="submit" disabled={busy}>
          {busy ? t("invite.busy") : t("invite.create")}
        </button>
        <p className={styles.note}>{t("invite.email", { email: info.email })}</p>
      </form>
    </main>
  );
}
