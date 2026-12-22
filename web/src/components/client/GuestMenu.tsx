// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import { useT } from "@/i18n/provider";
import { initialOf } from "@/lib/clientGallery";
import { useRouter } from "next/navigation";
import { useEffect, useId, useRef, useState, type FormEvent } from "react";
import styles from "./GuestMenu.module.css";

export type MenuPerson = { name: string; current: boolean };
type View = "list" | "rename" | "leave";

/** One color per place in the list, so two people with the same initial still look apart. */
const avatarColors = ["var(--accent)", "#3b82f6", "#3fb950", "#8b5cf6", "#e5483b"];

/**
 * Screens 39 to 41: the client's name opens who is reviewing on this browser. Another person takes over with their
 * own marks, "Someone else" gives a new name, and the person in use renames themselves or is forgotten here.
 */
export function GuestMenu({
  token,
  people,
  initialView,
  presetName,
}: {
  token: string;
  people: MenuPerson[];
  /** For design checks: the menu open at first, in this state (screens 39 to 41). */
  initialView?: View;
  /** For design checks: the new name being typed (screen 40). */
  presetName?: string;
}) {
  const t = useT();
  const router = useRouter();
  const me = people.find((p) => p.current) ?? people[0]!;
  // The person in use comes first. Everyone keeps their place in the stored list: the switch asks for that
  // place, and the color of the avatar stays the same whoever is in use.
  const shown = people
    .map((person, place) => ({ person, place }))
    .sort((a, b) => Number(b.person.current) - Number(a.person.current) || a.place - b.place);
  const [open, setOpen] = useState(initialView !== undefined);
  const [view, setView] = useState<View>(initialView ?? "list");
  const [name, setName] = useState(presetName ?? me.name);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const root = useRef<HTMLDivElement>(null);
  const button = useRef<HTMLButtonElement>(null);
  const ids = { menu: useId(), name: useId() };
  const base = `/s/${encodeURIComponent(token)}`;

  const close = () => {
    setOpen(false);
    setView("list");
    setError(null);
    button.current?.focus();
  };

  // a click elsewhere or Escape closes the menu
  useEffect(() => {
    if (!open || initialView) return;
    const away = (e: PointerEvent) => {
      if (root.current && !root.current.contains(e.target as Node)) close();
    };
    const key = (e: KeyboardEvent) => {
      if (e.key === "Escape") close();
    };
    document.addEventListener("pointerdown", away);
    document.addEventListener("keydown", key);
    return () => {
      document.removeEventListener("pointerdown", away);
      document.removeEventListener("keydown", key);
    };
  });

  const post = async (path: string, body?: unknown) =>
    fetch(`${base}/people/${path}`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(body ?? {}),
    }).catch(() => null);

  const done = () => {
    setBusy(false);
    setOpen(false);
    setView("list");
    router.refresh();
  };

  const switchTo = async (index: number) => {
    if (busy) return;
    if (people[index]?.current) return close();
    setBusy(true);
    const res = await post("switch", { index });
    if (res?.ok) return done();
    setBusy(false);
    setError(t(res?.status === 410 ? "guest.gone" : "guest.failed"));
    if (res?.status === 410) router.refresh();
  };

  const rename = async (e: FormEvent) => {
    e.preventDefault();
    if (busy) return;
    const clean = name.trim();
    if (!clean || clean.length > 80) return setError(t("guest.nameInvalid"));
    if (clean === me.name) return close();
    setBusy(true);
    const res = await post("rename", { displayName: clean });
    if (res?.ok) return done();
    setBusy(false);
    setError(t(res?.status === 422 ? "guest.nameInvalid" : "guest.failed"));
  };

  const leave = async () => {
    if (busy) return;
    setBusy(true);
    const res = await post("leave");
    if (res?.ok) return done();
    setBusy(false);
    setError(t("guest.failed"));
  };

  return (
    <div ref={root} className={styles.root}>
      <button
        ref={button}
        type="button"
        className={`${styles.chip} ${open ? styles.chipOpen : ""}`}
        aria-haspopup="true"
        aria-expanded={open}
        aria-controls={open ? ids.menu : undefined}
        aria-label={t("guest.menu", { name: me.name })}
        onClick={() => (open ? close() : setOpen(true))}
      >
        <span className={styles.avatar} aria-hidden="true">
          {initialOf(me.name)}
        </span>
        <span className={styles.chipName}>{me.name}</span>
        <span className={styles.chevron} aria-hidden="true">
          ▾
        </span>
      </button>
      {open ? (
        <div id={ids.menu} className={styles.menu}>
          <h2 className={styles.heading}>{t("guest.onBrowser")}</h2>
          <ul className={styles.people}>
            {shown.map(({ person: p, place: i }) => (
              <li key={i}>
                <button
                  type="button"
                  className={`${styles.person} ${p.current ? styles.current : ""}`}
                  aria-current={p.current ? "true" : undefined}
                  disabled={busy}
                  onClick={() => switchTo(i)}
                >
                  <span
                    className={styles.personAvatar}
                    style={{
                      background: avatarColors[i % avatarColors.length],
                      color: i % avatarColors.length === 0 ? "var(--on-accent)" : "#fff",
                    }}
                    aria-hidden="true"
                  >
                    {initialOf(p.name)}
                  </span>
                  <span className={styles.personName}>{p.name}</span>
                  {p.current ? (
                    <span className={styles.check} aria-hidden="true">
                      ✓
                    </span>
                  ) : null}
                </button>
              </li>
            ))}
            <li>
              <a className={styles.person} href={`${base}?join=1`}>
                <span className={styles.plus} aria-hidden="true">
                  +
                </span>
                {t("guest.someoneElse")}
              </a>
            </li>
          </ul>
          <div className={styles.divider} />
          {view === "list" ? (
            <div className={styles.actions}>
              <button
                type="button"
                className={styles.action}
                onClick={() => {
                  setName(me.name);
                  setError(null);
                  setView("rename");
                }}
              >
                {t("guest.changeName")}
              </button>
              <button
                type="button"
                className={`${styles.action} ${styles.danger}`}
                onClick={() => {
                  setError(null);
                  setView("leave");
                }}
              >
                {t("guest.leave")}
              </button>
            </div>
          ) : null}
          {view === "rename" ? (
            <form className={styles.form} onSubmit={rename}>
              <label className={styles.label} htmlFor={ids.name}>
                {t("guest.yourName")}
              </label>
              <input
                id={ids.name}
                className={styles.input}
                value={name}
                maxLength={80}
                autoComplete="name"
                autoFocus
                onChange={(e) => setName(e.currentTarget.value)}
              />
              <p className={styles.hint}>{t("guest.renameHint")}</p>
              <div className={styles.buttons}>
                <button type="button" className={styles.cancel} onClick={() => setView("list")}>
                  {t("guest.cancel")}
                </button>
                <button type="submit" className={styles.save} disabled={busy}>
                  {t("guest.save")}
                </button>
              </div>
            </form>
          ) : null}
          {view === "leave" ? (
            <div className={styles.form} role="alertdialog" aria-labelledby={`${ids.menu}-q`}>
              <p id={`${ids.menu}-q`} className={styles.question}>
                {t("guest.leaveTitle", { name: me.name })}
              </p>
              <p className={styles.body}>{t("guest.leaveBody")}</p>
              <div className={`${styles.buttons} ${styles.leaveButtons}`}>
                <button
                  type="button"
                  className={styles.cancel}
                  onClick={() => setView("list")}
                  autoFocus
                >
                  {t("guest.cancel")}
                </button>
                <button type="button" className={styles.remove} disabled={busy} onClick={leave}>
                  {t("guest.remove")}
                </button>
              </div>
            </div>
          ) : null}
          {error ? (
            <p className={styles.error} role="alert">
              {error}
            </p>
          ) : null}
        </div>
      ) : null}
    </div>
  );
}
