// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { InviteResult, Member, ReviewTools, ShareLink } from "@/api/types";
import { useT } from "@/i18n/provider";
import type { MessageKey } from "@/i18n";
import {
  avatarColor,
  formatDay,
  inviteErrorKey,
  inviteUrl,
  putMember,
  roleCell,
} from "@/lib/people";
import { linkSummary, splitLinks } from "@/lib/share";
import { useEffect, useRef, useState, type FormEvent } from "react";
import shared from "./ShareDialog.module.css";
import styles from "./PeopleView.module.css";

type Load = { kind: "loading" } | { kind: "failed" } | { kind: "ready"; members: Member[] };
type Notice = { email: string; url: string } | { email: string; sent: true };

/**
 * Screen 42: invite people by email, see who has access and change it, and the links of the shoot, each with its
 * settings (screen 43).
 */
export function PeopleView({
  shootId,
  links,
  linksFailed,
  shootTools,
  copied,
  onCopy,
  onMake,
  onSettings,
  onDone,
  onChanged,
  onLinkMayHaveChanged,
  preset,
  error: linkError,
}: {
  shootId: string;
  /** The links of the shoot, null while they load. */
  links: ShareLink[] | null;
  linksFailed: boolean;
  shootTools: ReviewTools;
  /** The link whose address was copied last. */
  copied: string | null;
  onCopy: (link: ShareLink) => void;
  onMake: () => void;
  onSettings: (link: ShareLink) => void;
  onDone: () => void;
  error: string | null;
  onChanged: () => void;
  /** An invitation for a client can make the link: look for it again. */
  onLinkMayHaveChanged: () => void;
  /** The people to show, for design checks. */
  preset?: Member[];
}) {
  const t = useT();
  const [load, setLoad] = useState<Load>(
    preset ? { kind: "ready", members: preset } : { kind: "loading" },
  );
  const [email, setEmail] = useState("");
  const [role, setRole] = useState<"collaborator" | "client">("client");
  const [guest, setGuest] = useState<Member | null>(null);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<Notice | null>(null);
  const [inviteCopied, setInviteCopied] = useState(false);
  const emailField = useRef<HTMLInputElement>(null);

  useEffect(() => {
    if (preset) return;
    let alive = true;
    fetch(`/v1/shoots/${shootId}/members`)
      .then(async (res) => {
        if (!res.ok) throw new Error(String(res.status));
        const body = (await res.json()) as { items: Member[] };
        if (alive) setLoad({ kind: "ready", members: body.items });
      })
      .catch(() => alive && setLoad({ kind: "failed" }));
    return () => {
      alive = false;
    };
  }, [shootId, preset]);

  const members = load.kind === "ready" ? load.members : [];
  const update = (fn: (list: Member[]) => Member[]) =>
    setLoad((l) => (l.kind === "ready" ? { kind: "ready", members: fn(l.members) } : l));

  const problem = async (res: Response | null) => {
    const code = res
      ? ((await res.json().catch(() => null)) as { code?: string } | null)?.code
      : undefined;
    setError(t(inviteErrorKey(code) as MessageKey));
  };

  const invite = async (e: FormEvent) => {
    e.preventDefault();
    if (busy) return;
    setBusy(true);
    setError(null);
    setNotice(null);
    const res = await fetch(`/v1/shoots/${shootId}/members`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ email: email.trim(), role, ...(guest ? { guestId: guest.id } : {}) }),
    }).catch(() => null);
    setBusy(false);
    if (!res?.ok) return problem(res);
    const made = (await res.json()) as InviteResult;
    update((list) => [...list.filter((m) => m.id !== guest?.id), made.member]);
    setNotice(
      made.acceptUrl
        ? {
            email: made.member.email ?? email,
            url: inviteUrl(made.acceptUrl, window.location.origin),
          }
        : { email: made.member.email ?? email, sent: true },
    );
    setEmail("");
    setGuest(null);
    onChanged();
    if (role === "client") onLinkMayHaveChanged();
  };

  const changeRole = async (m: Member, value: string) => {
    setError(null);
    if (value === "remove" || value === "withdraw") {
      const res = await fetch(`/v1/shoots/${shootId}/members/${m.id}`, { method: "DELETE" }).catch(
        () => null,
      );
      if (!res?.ok) return problem(res);
      update((list) => list.filter((x) => x.id !== m.id));
      onChanged();
      return;
    }
    if (value === m.role) return;
    const res = await fetch(`/v1/shoots/${shootId}/members/${m.id}`, {
      method: "PATCH",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ role: value }),
    }).catch(() => null);
    if (!res?.ok) return problem(res);
    const changed = (await res.json()) as Member;
    update((list) => putMember(list, changed));
    onChanged();
    if (value === "client") onLinkMayHaveChanged();
  };

  const makeAccount = (m: Member) => {
    setGuest(m);
    setRole("client");
    setError(null);
    emailField.current?.focus();
  };

  const copyInvite = async (url: string) => {
    try {
      await navigator.clipboard.writeText(url);
      setInviteCopied(true);
    } catch {
      setInviteCopied(false);
    }
  };

  return (
    <div className={styles.wrap}>
      <h2 id="share-title" className={shared.title}>
        {t("people.title")}
      </h2>
      <p className={shared.subtitle}>{t("people.subtitle")}</p>

      <form className={styles.invite} onSubmit={invite}>
        <input
          ref={emailField}
          type="email"
          required
          className={styles.email}
          value={email}
          placeholder={
            guest ? t("people.emailFor", { name: guest.displayName }) : t("people.email")
          }
          aria-label={t("people.email")}
          autoComplete="off"
          maxLength={254}
          onChange={(e) => setEmail(e.currentTarget.value)}
        />
        <select
          className={styles.select}
          value={role}
          disabled={guest !== null}
          aria-label={t("people.role")}
          onChange={(e) => setRole(e.currentTarget.value as "collaborator" | "client")}
        >
          <option value="client">{t("role.client")}</option>
          <option value="collaborator">{t("role.collaborator")}</option>
        </select>
        <button type="submit" className={styles.send} disabled={busy}>
          {busy ? t("people.sending") : t("people.send")}
        </button>
      </form>
      {guest ? (
        <p className={styles.note}>
          {t("people.emailFor", { name: guest.displayName })}{" "}
          <button type="button" className={styles.linkButton} onClick={() => setGuest(null)}>
            {t("people.cancelGuest")}
          </button>
        </p>
      ) : null}
      {error ? (
        <p className={styles.problem} role="alert">
          {error}
        </p>
      ) : null}
      {notice ? (
        <div className={styles.note} role="status">
          {"sent" in notice ? (
            t("people.sent", { email: notice.email })
          ) : (
            <>
              {t("people.noMail", { email: notice.email })}
              <span className={styles.handLink}>
                <code>{notice.url}</code>
                <button
                  type="button"
                  className={styles.linkButton}
                  onClick={() => copyInvite(notice.url)}
                >
                  {inviteCopied ? t("people.copied") : t("people.copyInvite")}
                </button>
              </span>
            </>
          )}
        </div>
      ) : null}

      <h3 className={styles.heading}>{t("people.section")}</h3>
      {load.kind === "loading" ? <p className={shared.status}>{t("people.loading")}</p> : null}
      {load.kind === "failed" ? (
        <p className={shared.status} role="alert">
          {t("people.loadFailed")}
        </p>
      ) : null}
      <ul className={styles.people}>
        {members.map((m, i) => (
          <li key={m.id} className={styles.person}>
            <span
              className={styles.avatar}
              style={{ background: avatarColor(i) }}
              aria-hidden="true"
            />
            <span className={styles.who}>
              <span className={styles.name}>
                {m.kind === "invited" ? m.email : m.displayName}
                {m.isYou ? ` ${t("people.you")}` : ""}
              </span>
              {m.kind !== "invited" && m.email ? (
                <span className={styles.detail}>{m.email}</span>
              ) : null}
              {m.kind === "member" ? (
                <span className={styles.detail}>{t("people.account")}</span>
              ) : null}
              {m.kind === "guest" ? (
                <span className={styles.detail}>
                  {m.linkLabel ? t("people.guestVia", { link: m.linkLabel }) : t("people.guest")}
                  {"  ·  "}
                  <button
                    type="button"
                    className={styles.linkButton}
                    onClick={() => makeAccount(m)}
                  >
                    {t("people.createAccount")}
                  </button>
                </span>
              ) : null}
              {m.kind === "invited" ? (
                <span className={styles.detail}>
                  {t("people.invited", { date: formatDay(m.expiresAt) })}
                </span>
              ) : null}
            </span>
            <RoleCell member={m} onChange={(value) => changeRole(m, value)} />
          </li>
        ))}
      </ul>

      <LinkList
        links={links}
        failed={linksFailed}
        shootTools={shootTools}
        copied={copied}
        onCopy={onCopy}
        onMake={onMake}
        onSettings={onSettings}
      />
      {linkError ? (
        <p className={shared.error} role="alert">
          {linkError}
        </p>
      ) : null}

      <button type="button" className={`${shared.primary} ${styles.done}`} onClick={onDone}>
        {t("share.done")}
      </button>
    </div>
  );
}

function RoleCell({ member, onChange }: { member: Member; onChange: (value: string) => void }) {
  const t = useT();
  const cell = roleCell(member);
  if (cell.kind === "text") return <span className={styles.role}>{t(`role.${member.role}`)}</span>;
  return (
    <select
      className={styles.roleSelect}
      value={member.role}
      aria-label={`${t("people.role")}: ${member.kind === "invited" ? member.email : member.displayName}`}
      onChange={(e) => onChange(e.currentTarget.value)}
    >
      {cell.roles.length === 0 ? (
        <option value={member.role}>{t(`role.${member.role}`)}</option>
      ) : null}
      {cell.roles.map((r) => (
        <option key={r} value={r}>
          {t(`role.${r}`)}
        </option>
      ))}
      <option value={cell.remove}>
        {t(cell.remove === "withdraw" ? "people.withdraw" : "people.remove")}
      </option>
    </select>
  );
}

/** The links of the shoot (screen 42): the ones in use as cards, the ended ones folded away. */
function LinkList({
  links,
  failed,
  shootTools,
  copied,
  onCopy,
  onMake,
  onSettings,
}: {
  links: ShareLink[] | null;
  failed: boolean;
  shootTools: ReviewTools;
  copied: string | null;
  onCopy: (link: ShareLink) => void;
  onMake: () => void;
  onSettings: (link: ShareLink) => void;
}) {
  const t = useT();
  const [showEnded, setShowEnded] = useState(false);
  const { active, ended } = splitLinks(links ?? []);
  return (
    <section aria-labelledby="people-links">
      <div className={styles.linksHead}>
        <h3 id="people-links" className={styles.heading}>
          {t("links.heading")}
        </h3>
        <button type="button" className={styles.newLink} onClick={onMake}>
          <span aria-hidden="true">+&nbsp;&nbsp;</span>
          {t("links.new")}
        </button>
      </div>
      {failed ? (
        <p className={styles.note} role="alert">
          {t("share.loadFailed")}
        </p>
      ) : null}
      {links === null && !failed ? <p className={styles.note}>{t("share.loading")}</p> : null}
      {links !== null && active.length === 0 ? (
        <p className={styles.note}>{t("links.none")}</p>
      ) : null}
      <ul className={styles.links}>
        {active.map((l) => (
          <li key={l.id} className={styles.linkCard}>
            <div className={styles.linkText}>
              <p className={styles.linkName}>
                <span>{l.label}</span>
                <span
                  className={`${styles.modeChip} ${l.mode === "presentation" ? styles.chipPresent : ""}`}
                >
                  {t(`links.mode.${l.mode}`)}
                </span>
              </p>
              <p className={styles.linkMeta}>{linkSummary(t, l, shootTools)}</p>
            </div>
            <button
              type="button"
              className={styles.linkCopy}
              aria-label={t("links.copyOf", { name: l.label })}
              onClick={() => onCopy(l)}
            >
              {copied === l.id ? t("links.copied") : t("links.copy")}
            </button>
            <button
              type="button"
              className={styles.linkSettings}
              aria-label={t("links.settingsOf", { name: l.label })}
              onClick={() => onSettings(l)}
            >
              {t("links.settings")}
            </button>
          </li>
        ))}
      </ul>
      {ended.length > 0 ? (
        <>
          <button
            type="button"
            className={styles.ended}
            aria-expanded={showEnded}
            onClick={() => setShowEnded(!showEnded)}
          >
            <span aria-hidden="true">{showEnded ? "▾" : "▸"}&nbsp;&nbsp;</span>
            {t.plural("links.ended", ended.length)}
          </button>
          {showEnded ? (
            <ul className={styles.endedList}>
              {ended.map((l) => (
                <li key={l.id}>
                  <span>{l.label}</span>
                  <span>
                    {t("links.endedOn", {
                      date: formatDay(l.revokedAt ?? l.expiresAt),
                    })}
                  </span>
                </li>
              ))}
            </ul>
          ) : null}
        </>
      ) : null}
    </section>
  );
}
