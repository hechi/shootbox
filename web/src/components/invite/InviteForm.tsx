// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { InvitationAccepted, InvitationInfo } from "@/api/types";
import { useT } from "@/i18n/provider";
import { inviteMode, inviteTarget } from "@/lib/invite";
import { useState, type FormEvent } from "react";
import styles from "../client/GuestJoin.module.css";

const MIN_PASSWORD = 12;

/** The page of an invitation (screen 19): make an account, or sign in with the one the address has, and join. */
export function InviteForm({
  token,
  info,
  signedInAs,
}: {
  token: string;
  info: InvitationInfo;
  /** The email of the account that is signed in in this browser, if any. */
  signedInAs: string | null;
}) {
  const t = useT();
  const mode = inviteMode(info, signedInAs);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const inviter = info.invitedBy ?? info.studioName ?? "";

  const accept = async (body?: object) => {
    const res = await fetch(`/v1/invitations/${encodeURIComponent(token)}/accept`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(body ?? {}),
    });
    if (res.ok) return (await res.json()) as InvitationAccepted;
    if (res.status === 429) setError(t("invite.limited"));
    else if (res.status === 422) setError(t("invite.tooShort"));
    else setError(t("invite.failed"));
    return null;
  };

  async function submit(e: FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const data = new FormData(e.currentTarget);
    const name = String(data.get("name") ?? "").trim();
    const password = String(data.get("password") ?? "");
    setError(null);
    if (mode === "create" && !name) return setError(t("invite.nameNeeded"));
    if (mode === "create" && password.length < MIN_PASSWORD) return setError(t("invite.tooShort"));
    setBusy(true);
    try {
      if (mode === "signIn") {
        const login = await fetch("/v1/auth/login", {
          method: "POST",
          headers: { "content-type": "application/json" },
          body: JSON.stringify({ email: info.email, password }),
        });
        if (!login.ok) {
          setError(t(login.status === 429 ? "invite.limited" : "invite.wrongPassword"));
          return;
        }
      }
      const done = await accept(mode === "create" ? { displayName: name, password } : undefined);
      // a full page load, so that the pages of the shoot start with the new session
      if (done) window.location.assign(inviteTarget(info.role, done));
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
        <h1 className={styles.title}>{info.shootName}</h1>
        <p className={styles.text}>
          {mode === "create"
            ? t(info.role === "client" ? "invite.introClient" : "invite.introCollaborator", {
                inviter,
              })
            : mode === "signIn"
              ? t("invite.introSignIn", { inviter, email: info.email })
              : t("invite.introSignedIn", { inviter, email: info.email })}
        </p>
        {mode === "create" ? (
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
        ) : null}
        {mode !== "signedIn" ? (
          <input
            className={styles.input}
            name="password"
            type="password"
            placeholder={t(mode === "create" ? "invite.password" : "invite.passwordSignIn")}
            aria-label={t(mode === "create" ? "invite.password" : "invite.passwordSignIn")}
            autoComplete={mode === "create" ? "new-password" : "current-password"}
            required
            maxLength={256}
            autoFocus={mode === "signIn"}
          />
        ) : null}
        <p className={styles.error} role="alert">
          {error}
        </p>
        <button className={styles.button} type="submit" disabled={busy}>
          {busy
            ? t("invite.busy")
            : t(
                mode === "create"
                  ? "invite.create"
                  : mode === "signIn"
                    ? "invite.signIn"
                    : "invite.join",
              )}
        </button>
        <p className={styles.note}>{t("invite.email", { email: info.email })}</p>
      </form>
    </main>
  );
}
