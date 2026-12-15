// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { Member, ReviewTools, ShareLink, ShootMode } from "@/api/types";
import { useT } from "@/i18n/provider";
import {
  dateValue,
  expiryOf,
  publicUrl,
  toolChange,
  toolOn,
  toolRows,
  type ToolRow,
} from "@/lib/share";
import { useRouter } from "next/navigation";
import { useEffect, useRef, useState } from "react";
import { PeopleView } from "./PeopleView";
import styles from "./ShareDialog.module.css";

type Load = { kind: "loading" } | { kind: "failed" } | { kind: "ready"; links: ShareLink[] };

type View = "people" | "link";

/**
 * The Share button of the gallery and the dialog it opens: the people who have access and the links of the shoot
 * (screen 42), and from there the settings of one link (screen 43).
 */
export function ShareButton({
  shootId,
  mode,
  tools,
  className,
  initialOpen = false,
  preset,
  initialView = "people",
  people,
  endPreset = false,
}: {
  shootId: string;
  mode: ShootMode;
  tools: ReviewTools;
  className?: string;
  initialOpen?: boolean;
  /** The links to start from, for design checks; the settings view shows the first one. */
  preset?: ShareLink[];
  /** The part of the dialog to start with, for design checks. */
  initialView?: View;
  /** The people to start from, for design checks. */
  people?: Member[];
  /** For design checks: the question before ending the link is open (screen 44). */
  endPreset?: boolean;
}) {
  const t = useT();
  const [open, setOpen] = useState(initialOpen);
  return (
    <>
      <button type="button" className={className} onClick={() => setOpen(true)}>
        {t("gallery.share")}
      </button>
      {open ? (
        <ShareDialog
          shootId={shootId}
          mode={mode}
          tools={tools}
          onClose={() => setOpen(false)}
          preset={preset}
          initialView={initialView}
          people={people}
          endPreset={endPreset}
        />
      ) : null}
    </>
  );
}

function ShareDialog({
  shootId,
  tools: initialTools,
  onClose,
  preset,
  initialView,
  people,
  endPreset,
}: {
  shootId: string;
  mode: ShootMode;
  tools: ReviewTools;
  onClose: () => void;
  preset?: ShareLink[];
  initialView: View;
  people?: Member[];
  endPreset: boolean;
}) {
  const t = useT();
  const router = useRouter();
  const dialog = useRef<HTMLDialogElement>(null);
  const [load, setLoad] = useState<Load>(
    preset ? { kind: "ready", links: preset } : { kind: "loading" },
  );
  const [shootTools, setShootTools] = useState(initialTools);
  const [copied, setCopied] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [origin, setOrigin] = useState("");
  const [view, setView] = useState<View>(initialView);
  const [selected, setSelected] = useState<string | null>(preset?.[0]?.id ?? null);
  const changed = useRef(false);

  useEffect(() => {
    dialog.current?.showModal();
    // eslint-disable-next-line react-hooks/set-state-in-effect -- the address is only known in the browser
    setOrigin(window.location.origin);
  }, []);

  /** Reads the links of the shoot. `alive` stops it when the dialog is gone. */
  const loadLinks = (alive: () => boolean = () => true) =>
    fetch(`/v1/shoots/${shootId}/shares`)
      .then(async (res) => {
        if (!res.ok) throw new Error(String(res.status));
        const body = (await res.json()) as { items: ShareLink[] };
        if (alive()) setLoad({ kind: "ready", links: body.items });
      })
      .catch(() => alive() && setLoad({ kind: "failed" }));

  useEffect(() => {
    if (preset) return;
    let alive = true;
    void loadLinks(() => alive);
    return () => {
      alive = false;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps -- loadLinks only depends on the shoot
  }, [shootId, preset]);

  const send = async (url: string, method: string, body?: object): Promise<Response | null> => {
    setError(null);
    const res = await fetch(url, {
      method,
      headers: body ? { "content-type": "application/json" } : undefined,
      body: body ? JSON.stringify(body) : undefined,
    }).catch(() => null);
    if (!res?.ok) {
      setError(t("share.saveFailed"));
      return null;
    }
    changed.current = true;
    return res;
  };

  const links = load.kind === "ready" ? load.links : [];
  const link = links.find((l) => l.id === selected) ?? null;

  /** Puts a link as the server has it into the list. */
  const put = (next: ShareLink) =>
    setLoad((l) =>
      l.kind === "ready"
        ? { kind: "ready", links: l.links.map((x) => (x.id === next.id ? next : x)) }
        : l,
    );

  /** A change moves at once and goes back if the server says no. */
  const patchLink = async (target: ShareLink, body: object, optimistic?: Partial<ShareLink>) => {
    if (optimistic) put({ ...target, ...optimistic });
    const res = await send(`/v1/shares/${target.id}`, "PATCH", body);
    if (!res) {
      put(target);
      return false;
    }
    put((await res.json()) as ShareLink);
    return true;
  };

  const make = async () => {
    const res = await send(`/v1/shoots/${shootId}/shares`, "POST", { role: "client" });
    if (!res) return;
    const made = (await res.json()) as ShareLink;
    setLoad((l) => ({ kind: "ready", links: [made, ...(l.kind === "ready" ? l.links : [])] }));
    setSelected(made.id);
    setView("link");
  };

  const switchTool = async (target: ShareLink, row: ToolRow, on: boolean) => {
    const change = toolChange(row, on, shootTools);
    const before = shootTools;
    if (change.shoot) {
      // the switch moves at once, also while the shoot is changed first
      put({ ...target, permissions: { ...target.permissions, ...change.link } });
      setShootTools({ ...shootTools, ...change.shoot });
      if (!(await send(`/v1/shoots/${shootId}`, "PATCH", { enabledTools: change.shoot }))) {
        setShootTools(before);
        put(target);
        return;
      }
    }
    await patchLink(
      target,
      { permissions: change.link },
      { permissions: { ...target.permissions, ...change.link } },
    );
  };

  /** "Colored flags" is a setting of the shoot (the team's Yes, Maybe, No): it moves at once and goes back if the server says no. */
  const switchFlags = async (on: boolean) => {
    const before = shootTools;
    setShootTools({ ...shootTools, coloredFlags: on });
    if (!(await send(`/v1/shoots/${shootId}`, "PATCH", { enabledTools: { coloredFlags: on } })))
      setShootTools(before);
  };

  const copy = async (target: ShareLink) => {
    try {
      await navigator.clipboard.writeText(publicUrl(target, origin));
      setCopied(target.id);
    } catch {
      setCopied(null);
      setError(t("share.copyFailed"));
    }
  };

  const end = async (target: ShareLink) => {
    if (!(await send(`/v1/shares/${target.id}`, "DELETE"))) return;
    put({ ...target, revokedAt: new Date().toISOString() });
    setView("people");
    void loadLinks();
  };

  const close = () => {
    dialog.current?.close();
    onClose();
    // the badge and the counts of the gallery may have changed
    if (changed.current) router.refresh();
  };

  return (
    <dialog
      ref={dialog}
      className={styles.dialog}
      aria-labelledby="share-title"
      onCancel={close}
      onClose={onClose}
    >
      <button type="button" className={styles.x} onClick={close} aria-label={t("share.close")}>
        ×
      </button>
      {view === "people" || !link ? (
        <PeopleView
          shootId={shootId}
          links={load.kind === "ready" ? load.links : null}
          linksFailed={load.kind === "failed"}
          shootTools={shootTools}
          copied={copied}
          onCopy={copy}
          onMake={make}
          onSettings={(l) => {
            setSelected(l.id);
            setCopied(null);
            setView("link");
          }}
          onDone={close}
          onChanged={() => {
            changed.current = true;
          }}
          onLinkMayHaveChanged={() => void loadLinks()}
          preset={people}
          error={error}
        />
      ) : (
        <LinkSettings
          key={link.id}
          link={link}
          origin={origin}
          shootTools={shootTools}
          copied={copied === link.id}
          error={error}
          endPreset={endPreset}
          onBack={() => setView("people")}
          onCopy={() => copy(link)}
          onPatch={(body, optimistic) => patchLink(link, body, optimistic)}
          onSwitchTool={(row, on) => switchTool(link, row, on)}
          onSwitchFlags={switchFlags}
          onEnd={() => end(link)}
          onDone={close}
          onError={setError}
        />
      )}
    </dialog>
  );
}

/** Screen 43: the settings of one link, and ending it (screen 44). */
function LinkSettings({
  link,
  origin,
  shootTools,
  copied,
  error,
  endPreset,
  onBack,
  onCopy,
  onPatch,
  onSwitchTool,
  onSwitchFlags,
  onEnd,
  onDone,
  onError,
}: {
  link: ShareLink;
  origin: string;
  shootTools: ReviewTools;
  copied: boolean;
  error: string | null;
  endPreset: boolean;
  onBack: () => void;
  onCopy: () => void;
  onPatch: (body: object, optimistic?: Partial<ShareLink>) => Promise<boolean>;
  onSwitchTool: (row: ToolRow, on: boolean) => void;
  onSwitchFlags: (on: boolean) => void;
  onEnd: () => void;
  onDone: () => void;
  onError: (message: string | null) => void;
}) {
  const t = useT();
  const [label, setLabel] = useState(link.label);
  const [password, setPassword] = useState("");
  const [ending, setEnding] = useState(endPreset);
  const cancelEnd = useRef<HTMLButtonElement>(null);
  const people = link.peopleCount ?? 0;

  // the question takes the focus on Cancel, so a stray Enter ends nothing
  useEffect(() => {
    if (ending && !endPreset) cancelEnd.current?.focus();
  }, [ending, endPreset]);

  const saveLabel = async () => {
    const clean = label.trim();
    if (clean === link.label) return;
    if (!clean || clean.length > 80) {
      onError(t("link.nameInvalid"));
      setLabel(link.label);
      return;
    }
    await onPatch({ label: clean }, { label: clean });
  };

  const savePassword = async () => {
    if (password.length === 0) return;
    if (password.length < 6) {
      onError(t("share.passwordShort"));
      return;
    }
    if (await onPatch({ password })) setPassword("");
  };

  return (
    <div className={styles.linkView}>
      <button type="button" className={styles.backLeft} onClick={onBack}>
        {t("link.back")}
      </button>
      <h2 id="share-title" className={`${styles.title} ${styles.linkTitle}`}>
        {link.label}
      </h2>
      <p className={styles.subtitle}>
        {t(link.passwordProtected ? "link.subtitlePassword" : "link.subtitle")}
        {people > 0 ? ` ${t.plural("link.opened", people)}` : ""}
      </p>

      <div className={styles.linkRow}>
        <input
          autoFocus
          className={styles.url}
          readOnly
          value={publicUrl(link, origin)}
          aria-label={t("share.link")}
          onFocus={(e) => e.currentTarget.select()}
        />
        <button type="button" className={styles.copy} onClick={onCopy}>
          {copied ? t("share.copied") : t("share.copy")}
        </button>
      </div>

      <div className={styles.pair}>
        <div>
          <label className={styles.label} htmlFor="link-name">
            {t("link.name")}
          </label>
          <input
            id="link-name"
            className={styles.input}
            value={label}
            maxLength={80}
            onChange={(e) => setLabel(e.currentTarget.value)}
            onBlur={saveLabel}
            onKeyDown={(e) => {
              if (e.key === "Enter") {
                e.preventDefault();
                void saveLabel();
              }
            }}
          />
        </div>
        <div>
          <label className={styles.label} htmlFor="link-role">
            {t("link.opensAs")}
          </label>
          <select
            id="link-role"
            className={styles.input}
            value={link.role}
            onChange={(e) => {
              const role = e.currentTarget.value as ShareLink["role"];
              void onPatch({ role }, { role });
            }}
          >
            <option value="client">{t("role.client")}</option>
            <option value="collaborator">{t("role.collaborator")}</option>
          </select>
        </div>
      </div>

      <h3 className={styles.label}>{t("link.mode")}</h3>
      <div className={styles.modes} role="radiogroup" aria-label={t("link.mode")}>
        {(["collaboration", "presentation"] as const).map((m) => (
          <button
            key={m}
            type="button"
            role="radio"
            aria-checked={link.mode === m}
            className={`${styles.mode} ${link.mode === m ? styles.modeOn : ""}`}
            onClick={() => link.mode !== m && onPatch({ mode: m }, { mode: m })}
          >
            <span className={styles.modeTitle}>{t(`new.mode.${m}`)}</span>
            <span className={styles.modeText}>{t(`share.mode.${m}.text`)}</span>
          </button>
        ))}
      </div>

      <h3 className={styles.label}>{t("share.tools")}</h3>
      <div className={`${styles.grid} ${styles.tools}`}>
        {toolRows.map((row) => (
          <label key={row.key} className={styles.row}>
            <span>{t(`share.tool.${row.key}`)}</span>
            <input
              type="checkbox"
              role="switch"
              className={styles.toggle}
              checked={toolOn(row, link, shootTools)}
              onChange={(e) => onSwitchTool(row, e.currentTarget.checked)}
            />
          </label>
        ))}
      </div>

      <h3 className={`${styles.label} ${styles.labelSecurity}`}>{t("share.security")}</h3>
      <div className={styles.grid}>
        <div className={styles.field}>
          <label htmlFor="share-password">{t("share.password")}</label>
          <input
            id="share-password"
            type="password"
            className={styles.input}
            value={password}
            placeholder={link.passwordProtected ? t("share.passwordSet") : t("share.passwordNone")}
            autoComplete="new-password"
            maxLength={256}
            onChange={(e) => setPassword(e.currentTarget.value)}
            onBlur={savePassword}
            onKeyDown={(e) => {
              if (e.key === "Enter") {
                e.preventDefault();
                void savePassword();
              }
            }}
          />
          {link.passwordProtected ? (
            <button
              type="button"
              className={styles.link}
              onClick={() => onPatch({ password: null })}
            >
              {t("share.passwordRemove")}
            </button>
          ) : null}
        </div>
        <div className={styles.field}>
          <label htmlFor="share-expires">{t("link.ends")}</label>
          <input
            id="share-expires"
            type="date"
            className={styles.input}
            value={dateValue(link.expiresAt)}
            onChange={(e) => onPatch({ expiresAt: expiryOf(e.currentTarget.value) })}
          />
          {link.expiresAt ? (
            <button
              type="button"
              className={styles.link}
              onClick={() => onPatch({ expiresAt: null })}
            >
              {t("share.expiresClear")}
            </button>
          ) : null}
        </div>
        <label className={styles.row}>
          <span>{t("share.branding")}</span>
          <input
            type="checkbox"
            role="switch"
            className={styles.toggle}
            checked={link.useBranding !== false}
            onChange={(e) => {
              const useBranding = e.currentTarget.checked;
              void onPatch({ useBranding }, { useBranding });
            }}
          />
        </label>
        <label className={styles.row}>
          <span>{t("share.flags")}</span>
          <span className={styles.rowHint}>{t("share.flagsHint")}</span>
          <input
            type="checkbox"
            role="switch"
            className={styles.toggle}
            checked={shootTools.coloredFlags !== false}
            onChange={(e) => onSwitchFlags(e.currentTarget.checked)}
          />
        </label>
        <label className={styles.row}>
          <span>{t("people.guestsRegister")}</span>
          <input
            type="checkbox"
            role="switch"
            className={styles.toggle}
            checked={Boolean(link.guestsMayRegister)}
            onChange={(e) => {
              const guestsMayRegister = e.currentTarget.checked;
              void onPatch({ guestsMayRegister }, { guestsMayRegister });
            }}
          />
        </label>
      </div>

      <p className={styles.error} role="alert">
        {error}
      </p>
      {ending ? (
        <div className={styles.endBox} role="alertdialog" aria-labelledby="end-title">
          <div>
            <p id="end-title" className={styles.endTitle}>
              {t("link.endTitle", { name: link.label })}
            </p>
            <p className={styles.endBody}>
              {people > 0 ? t.plural("link.endBody", people) : t("link.endBodyNobody")}
            </p>
          </div>
          <button
            ref={cancelEnd}
            type="button"
            className={styles.endCancel}
            onClick={() => setEnding(false)}
          >
            {t("link.cancel")}
          </button>
          <button type="button" className={styles.endConfirm} onClick={onEnd}>
            {t("link.endConfirm")}
          </button>
        </div>
      ) : (
        <div className={styles.footer}>
          <button type="button" className={styles.endLink} onClick={() => setEnding(true)}>
            {t("link.end")}
          </button>
          <button type="button" className={`${styles.primary} ${styles.done}`} onClick={onDone}>
            {t("share.done")}
          </button>
        </div>
      )}
    </div>
  );
}
