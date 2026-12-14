// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { Member, ReviewTools, ShareLink, ShootMode } from "@/api/types";
import { useT } from "@/i18n/provider";
import {
  activeClientLink,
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

type Load = { kind: "loading" } | { kind: "failed" } | { kind: "ready"; link: ShareLink | null };

type View = "people" | "link";

/**
 * The Share button of the gallery and the dialog it opens: the people who have access, with an invitation and the
 * switches for the clients' tools (screen 17), and from there the settings of the link (screen 06).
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
}: {
  shootId: string;
  mode: ShootMode;
  tools: ReviewTools;
  className?: string;
  initialOpen?: boolean;
  /** A link to start from, for design checks. */
  preset?: ShareLink;
  /** The part of the dialog to start with, for design checks. */
  initialView?: View;
  /** The people to start from, for design checks. */
  people?: Member[];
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
        />
      ) : null}
    </>
  );
}

function ShareDialog({
  shootId,
  mode: initialMode,
  tools: initialTools,
  onClose,
  preset,
  initialView,
  people,
}: {
  shootId: string;
  mode: ShootMode;
  tools: ReviewTools;
  onClose: () => void;
  preset?: ShareLink;
  initialView: View;
  people?: Member[];
}) {
  const t = useT();
  const router = useRouter();
  const dialog = useRef<HTMLDialogElement>(null);
  const urlField = useRef<HTMLInputElement>(null);
  const [load, setLoad] = useState<Load>(
    preset ? { kind: "ready", link: preset } : { kind: "loading" },
  );
  const [mode, setMode] = useState(initialMode);
  const [shootTools, setShootTools] = useState(initialTools);
  const [copied, setCopied] = useState<"yes" | "failed" | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [password, setPassword] = useState("");
  const [origin, setOrigin] = useState("");
  const [view, setView] = useState<View>(initialView);
  const changed = useRef(false);

  useEffect(() => {
    dialog.current?.showModal();
    // eslint-disable-next-line react-hooks/set-state-in-effect -- the address is only known in the browser
    setOrigin(window.location.origin);
  }, []);

  /** Reads the links of the shoot and takes the one clients use. `alive` stops it when the dialog is gone. */
  const loadLink = (alive: () => boolean = () => true) =>
    fetch(`/v1/shoots/${shootId}/shares`)
      .then(async (res) => {
        if (!res.ok) throw new Error(String(res.status));
        const body = (await res.json()) as { items: ShareLink[] };
        if (alive()) setLoad({ kind: "ready", link: activeClientLink(body.items) ?? null });
      })
      .catch(() => alive() && setLoad({ kind: "failed" }));

  useEffect(() => {
    if (preset) return;
    let alive = true;
    void loadLink(() => alive);
    return () => {
      alive = false;
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps -- loadLink only depends on the shoot
  }, [shootId, preset]);

  const send = async (url: string, method: string, body: object): Promise<Response | null> => {
    setError(null);
    const res = await fetch(url, {
      method,
      headers: { "content-type": "application/json" },
      body: JSON.stringify(body),
    }).catch(() => null);
    if (!res?.ok) {
      setError(t("share.saveFailed"));
      return null;
    }
    changed.current = true;
    return res;
  };

  const link = load.kind === "ready" ? load.link : null;

  const patchLink = async (body: object) => {
    if (!link) return false;
    const res = await send(`/v1/shares/${link.id}`, "PATCH", body);
    if (!res) return false;
    setLoad({ kind: "ready", link: (await res.json()) as ShareLink });
    return true;
  };

  const make = async () => {
    const res = await send(`/v1/shoots/${shootId}/shares`, "POST", { role: "client" });
    if (res) setLoad({ kind: "ready", link: (await res.json()) as ShareLink });
  };

  /** "Your branding" moves at once and goes back if the server says no. */
  const switchBranding = async (on: boolean) => {
    if (!link) return;
    const before = link;
    setLoad({ kind: "ready", link: { ...link, useBranding: on } });
    if (!(await patchLink({ useBranding: on }))) setLoad({ kind: "ready", link: before });
  };

  const chooseMode = async (next: ShootMode) => {
    if (next === mode) return;
    const before = mode;
    setMode(next);
    const res = await send(`/v1/shoots/${shootId}`, "PATCH", { mode: next });
    if (!res) setMode(before);
  };

  /** "Colored flags" is a setting of the gallery: it moves at once and goes back if the server says no. */
  const switchColoredFlags = async (on: boolean) => {
    const before = shootTools;
    setShootTools({ ...shootTools, coloredFlags: on });
    if (!(await send(`/v1/shoots/${shootId}`, "PATCH", { enabledTools: { coloredFlags: on } })))
      setShootTools(before);
  };

  /** "Guests may create an account" moves at once and goes back if the server says no. */
  const switchRegister = async (on: boolean) => {
    if (!link) return;
    const before = link;
    setLoad({ kind: "ready", link: { ...link, guestsMayRegister: on } });
    if (!(await patchLink({ guestsMayRegister: on }))) setLoad({ kind: "ready", link: before });
  };

  const switchTool = async (row: ToolRow, on: boolean) => {
    if (!link) return;
    const change = toolChange(row, on, shootTools);
    const before = { link, shootTools };
    // the switch moves at once; it goes back if the server says no
    setLoad({
      kind: "ready",
      link: { ...link, permissions: { ...link.permissions, ...change.link } },
    });
    if (change.shoot) setShootTools({ ...shootTools, ...change.shoot });
    const undo = () => {
      setLoad({ kind: "ready", link: before.link });
      setShootTools(before.shootTools);
    };
    if (
      change.shoot &&
      !(await send(`/v1/shoots/${shootId}`, "PATCH", { enabledTools: change.shoot }))
    )
      return undo();
    const res = await send(`/v1/shares/${link.id}`, "PATCH", { permissions: change.link });
    if (!res) return undo();
    setLoad({ kind: "ready", link: (await res.json()) as ShareLink });
  };

  const savePassword = async () => {
    if (password.length === 0) return;
    if (password.length < 6) {
      setError(t("share.passwordShort"));
      return;
    }
    if (await patchLink({ password })) setPassword("");
  };

  const copy = async () => {
    if (!link) return;
    try {
      await navigator.clipboard.writeText(publicUrl(link, origin));
      setCopied("yes");
    } catch {
      urlField.current?.select();
      setCopied("failed");
    }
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
      {view === "people" ? (
        <PeopleView
          shootId={shootId}
          link={link}
          shootTools={shootTools}
          copied={copied === "yes"}
          onCopy={copy}
          onMake={make}
          onSwitchTool={switchTool}
          onRegister={switchRegister}
          onLinkSettings={() => setView("link")}
          onDone={close}
          onChanged={() => {
            changed.current = true;
          }}
          onLinkMayHaveChanged={() => void loadLink()}
          preset={people}
        />
      ) : (
        <>
          <button type="button" className={styles.back} onClick={() => setView("people")}>
            {t("people.back")}
          </button>
          <h2 id="share-title" className={styles.title}>
            {t("share.title")}
          </h2>
          <p className={styles.subtitle}>
            {t(link?.passwordProtected ? "share.subtitlePassword" : "share.subtitle")}
          </p>

          {load.kind === "loading" ? <p className={styles.status}>{t("share.loading")}</p> : null}
          {load.kind === "failed" ? (
            <p className={styles.status} role="alert">
              {t("share.loadFailed")}
            </p>
          ) : null}
          {load.kind === "ready" && !link ? (
            <div className={styles.empty}>
              <p className={styles.status}>{t("share.none")}</p>
              <button type="button" className={styles.primary} onClick={make}>
                {t("share.make")}
              </button>
            </div>
          ) : null}

          {link ? (
            <>
              <div className={styles.linkRow}>
                <input
                  ref={urlField}
                  autoFocus
                  className={styles.url}
                  readOnly
                  value={publicUrl(link, origin)}
                  aria-label={t("share.link")}
                  onFocus={(e) => e.currentTarget.select()}
                />
                <button type="button" className={styles.copy} onClick={copy}>
                  {copied === "yes" ? t("share.copied") : t("share.copy")}
                </button>
              </div>
              {copied === "failed" ? <p className={styles.hint}>{t("share.copyFailed")}</p> : null}

              <h3 className={styles.label}>{t("share.mode")}</h3>
              <div className={styles.modes} role="radiogroup" aria-label={t("share.mode")}>
                {(["collaboration", "presentation"] as const).map((m) => (
                  <button
                    key={m}
                    type="button"
                    role="radio"
                    aria-checked={mode === m}
                    className={`${styles.mode} ${mode === m ? styles.modeOn : ""}`}
                    onClick={() => chooseMode(m)}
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
                      onChange={(e) => switchTool(row, e.currentTarget.checked)}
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
                    placeholder={
                      link.passwordProtected ? t("share.passwordSet") : t("share.passwordNone")
                    }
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
                      onClick={() => patchLink({ password: null })}
                    >
                      {t("share.passwordRemove")}
                    </button>
                  ) : null}
                </div>
                <div className={styles.field}>
                  <label htmlFor="share-expires">{t("share.expires")}</label>
                  <input
                    id="share-expires"
                    type="date"
                    className={styles.input}
                    value={dateValue(link.expiresAt)}
                    onChange={(e) => patchLink({ expiresAt: expiryOf(e.currentTarget.value) })}
                  />
                  {link.expiresAt ? (
                    <button
                      type="button"
                      className={styles.link}
                      onClick={() => patchLink({ expiresAt: null })}
                    >
                      {t("share.expiresClear")}
                    </button>
                  ) : null}
                </div>
                {(["watermark", "branding", "notify", "flags"] as const).map((k) => {
                  const usable = k === "branding" || k === "flags";
                  return (
                    <label
                      key={k}
                      className={styles.row}
                      title={usable ? undefined : t("share.later")}
                    >
                      <span>{t(`share.${k}`)}</span>
                      {k === "flags" ? (
                        <span className={styles.rowHint}>{t("share.flagsHint")}</span>
                      ) : null}
                      <input
                        type="checkbox"
                        role="switch"
                        className={styles.toggle}
                        checked={
                          k === "watermark"
                            ? Boolean(link.watermark)
                            : k === "branding"
                              ? link.useBranding !== false
                              : k === "flags"
                                ? shootTools.coloredFlags !== false
                                : link.notifyOnActivity !== false
                        }
                        disabled={!usable}
                        readOnly={!usable}
                        onChange={
                          k === "branding"
                            ? (e) => switchBranding(e.currentTarget.checked)
                            : k === "flags"
                              ? (e) => switchColoredFlags(e.currentTarget.checked)
                              : undefined
                        }
                      />
                    </label>
                  );
                })}
              </div>
            </>
          ) : null}

          <p className={styles.error} role="alert">
            {error}
          </p>
          <button type="button" className={`${styles.primary} ${styles.done}`} onClick={close}>
            {t("share.done")}
          </button>
        </>
      )}
    </dialog>
  );
}
