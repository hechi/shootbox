// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { TeamInviteResult, TeamMember } from "@/api/types";
import type { MessageKey } from "@/i18n";
import { useT } from "@/i18n/provider";
import { avatarColor, formatDay } from "@/lib/people";
import { inviteRoles, joinUrl, putTeamMember, rowAccess, teamErrorKey } from "@/lib/team";
import Link from "next/link";
import { useState, type FormEvent } from "react";
import { SettingsLinks } from "../settings/SettingsLinks";
import styles from "./Team.module.css";

type Notice = { email: string; url?: string };

/** Screen 20: who works in the studio, invitations, roles, and disabling people. */
export function Team({ initial }: { initial: TeamMember[] }) {
  const t = useT();
  const [members, setMembers] = useState(initial);
  const mine = members.find((m) => m.isYou)?.role;
  const roles = inviteRoles(mine);
  const [email, setEmail] = useState("");
  const [role, setRole] = useState<"collaborator" | "admin">("collaborator");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<Notice | null>(null);
  const [copied, setCopied] = useState(false);

  const fail = async (res: Response | null) => {
    const code = res
      ? ((await res.json().catch(() => null)) as { code?: string } | null)?.code
      : undefined;
    setError(t(teamErrorKey(res?.status ?? 0, code) as MessageKey));
  };

  const invite = async (e: FormEvent) => {
    e.preventDefault();
    if (busy) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    const res = await fetch("/v1/org/members", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ email: email.trim(), role }),
    }).catch(() => null);
    setBusy(false);
    if (!res?.ok) return fail(res);
    const made = (await res.json()) as TeamInviteResult;
    setMembers((list) => [...list, made.member]);
    setNotice({
      email: made.member.email,
      url: made.acceptUrl ? joinUrl(made.acceptUrl, window.location.origin) : undefined,
    });
    setEmail("");
  };

  const change = async (m: TeamMember, body: object) => {
    setError(null);
    const res = await fetch(`/v1/org/members/${m.id}`, {
      method: "PATCH",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(body),
    }).catch(() => null);
    if (!res?.ok) return fail(res);
    const next = (await res.json()) as TeamMember;
    setMembers((list) => putTeamMember(list, next));
  };

  const withdraw = async (m: TeamMember) => {
    setError(null);
    const res = await fetch(`/v1/org/members/${m.id}`, { method: "DELETE" }).catch(() => null);
    if (!res?.ok) return fail(res);
    setMembers((list) => list.filter((x) => x.id !== m.id));
    setNotice((n) => (n?.email === m.email ? null : n));
  };

  const copy = async (url: string) => {
    try {
      await navigator.clipboard.writeText(url);
      setCopied(true);
    } catch {
      setCopied(false);
    }
  };

  return (
    <div className={styles.page}>
      <header className={styles.head}>
        <div>
          <h1 className={styles.title}>{t("team.title")}</h1>
          <p className={styles.subtitle}>{t("team.subtitle")}</p>
        </div>
        <nav className={styles.links}>
          <SettingsLinks current="team" />
          <Link href="/" className={styles.back}>
            {t("int.back")}
          </Link>
        </nav>
      </header>

      {roles.length > 0 ? (
        <form className={styles.invite} onSubmit={invite}>
          <input
            type="email"
            required
            className={styles.email}
            value={email}
            placeholder={t("team.email")}
            aria-label={t("team.email")}
            autoComplete="off"
            maxLength={254}
            onChange={(e) => setEmail(e.currentTarget.value)}
          />
          <select
            className={styles.select}
            value={role}
            aria-label={t("team.role")}
            onChange={(e) => setRole(e.currentTarget.value as "collaborator" | "admin")}
          >
            {roles.map((r) => (
              <option key={r} value={r}>
                {t(`role.${r}`)}
              </option>
            ))}
          </select>
          <button type="submit" className={styles.send} disabled={busy}>
            {busy ? t("team.sending") : t("team.send")}
          </button>
        </form>
      ) : null}
      {error ? (
        <p className={styles.problem} role="alert">
          {error}
        </p>
      ) : null}
      {notice ? (
        <div className={styles.note} role="status">
          {notice.url ? (
            <>
              {t("team.noMail", { email: notice.email })}
              <span className={styles.handLink}>
                <code>{notice.url}</code>
                <button type="button" className={styles.action} onClick={() => copy(notice.url!)}>
                  {copied ? t("team.copied") : t("team.copy")}
                </button>
              </span>
            </>
          ) : (
            t("team.sent", { email: notice.email })
          )}
        </div>
      ) : null}

      <h2 className={styles.label}>{t("team.section")}</h2>
      <ul className={styles.people}>
        {members.map((m, i) => {
          const access = rowAccess(mine, m);
          return (
            <li
              key={m.id}
              className={`${styles.person} ${m.status === "disabled" ? styles.off : ""}`}
            >
              <span
                className={styles.avatar}
                style={{ background: m.status === "invited" ? "#28282d" : avatarColor(i) }}
                aria-hidden="true"
              />
              <span className={styles.name}>
                {m.status === "invited" ? m.email : m.displayName}
                {m.isYou ? ` ${t("team.you")}` : ""}
              </span>
              <span className={styles.email2}>
                {m.status === "invited"
                  ? t("team.invitedUntil", { date: formatDay(m.expiresAt) })
                  : m.email}
              </span>
              {access.role ? (
                <select
                  className={styles.roleSelect}
                  value={m.role}
                  aria-label={`${t("team.role")}: ${m.displayName}`}
                  onChange={(e) => change(m, { role: e.currentTarget.value })}
                >
                  {(["collaborator", "admin"] as const)
                    .filter((r) => r === m.role || inviteRoles(mine).includes(r))
                    .map((r) => (
                      <option key={r} value={r}>
                        {t(`role.${r}`)}
                      </option>
                    ))}
                </select>
              ) : (
                <span className={styles.role}>{t(`role.${m.role}`)}</span>
              )}
              <span className={m.status === "disabled" ? styles.statusOff : styles.status}>
                {t(`team.status.${m.status}`)}
              </span>
              {access.toggle ? (
                <button
                  type="button"
                  className={`${styles.action} ${m.status === "disabled" ? styles.enable : ""}`}
                  onClick={() => change(m, { disabled: m.status !== "disabled" })}
                  aria-label={`${t(m.status === "disabled" ? "team.enable" : "team.disable")}: ${m.displayName}`}
                >
                  {t(m.status === "disabled" ? "team.enable" : "team.disable")}
                </button>
              ) : access.withdraw ? (
                <button
                  type="button"
                  className={styles.action}
                  onClick={() => withdraw(m)}
                  aria-label={`${t("team.withdraw")}: ${m.email}`}
                >
                  {t("team.withdraw")}
                </button>
              ) : (
                <span />
              )}
            </li>
          );
        })}
      </ul>
    </div>
  );
}
