// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { Branding, Theme } from "@/api/types";
import { useT } from "@/i18n/provider";
import { accentOf, changes, chosenAccent, draftOf, type Draft } from "@/lib/appearance";
import { logoLines, themes } from "@/lib/brand";
import { previewHref } from "@/lib/preview";
import { useState, type FormEvent } from "react";
import { SettingsLinks } from "../settings/SettingsLinks";
import styles from "./Appearance.module.css";

type Save = "idle" | "saving" | "saved" | "forbidden" | "failed";

/** Screen 16: the look of the galleries clients see, and the branding that goes with it. */
export function Appearance({ branding }: { branding: Branding }) {
  const t = useT();
  const [saved, setSaved] = useState<Draft>(() => draftOf(branding));
  const [draft, setDraft] = useState<Draft>(saved);
  const [state, setState] = useState<Save>("idle");
  const accent = accentOf(draft);
  const set = (patch: Partial<Draft>) => {
    setDraft((d) => ({ ...d, ...patch }));
    setState("idle");
  };

  const save = async (e: FormEvent) => {
    e.preventDefault();
    const body = changes(saved, draft);
    if (!body) {
      setState("saved");
      return;
    }
    setState("saving");
    const res = await fetch("/v1/org/branding", {
      method: "PUT",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(body),
    }).catch(() => null);
    if (!res?.ok) {
      setState(res?.status === 403 ? "forbidden" : "failed");
      return;
    }
    const next = draftOf((await res.json()) as Branding);
    setSaved(next);
    setDraft(next);
    setState("saved");
  };

  return (
    <form className={styles.page} onSubmit={save}>
      <header className={styles.head}>
        <div>
          <h1 className={styles.title}>{t("appearance.title")}</h1>
          <p className={styles.subtitle}>{t("appearance.subtitle")}</p>
        </div>
        <nav className={styles.links}>
          <SettingsLinks current="appearance" />
        </nav>
      </header>

      <h2 className={styles.label}>{t("appearance.theme")}</h2>
      <ThemePicker value={draft.theme} onPick={(theme) => set({ theme })} />

      <div className={styles.columns}>
        <div className={styles.column}>
          <h2 className={styles.label}>{t("appearance.proofing")}</h2>
          <div className={styles.brightness}>
            <label htmlFor="brightness">{t("appearance.brightness")}</label>
            <input
              id="brightness"
              type="range"
              min={0}
              max={100}
              value={draft.proofingCanvasBrightness}
              style={{ "--fill": `${draft.proofingCanvasBrightness}%` } as React.CSSProperties}
              onChange={(e) => set({ proofingCanvasBrightness: Number(e.currentTarget.value) })}
            />
          </div>
          <p className={styles.note}>{t("appearance.brightnessNote")}</p>
          <ul className={styles.switches}>
            <Switch
              label={t("appearance.icc")}
              on={draft.showColorProfile}
              onChange={(v) => set({ showColorProfile: v })}
            />
            <Switch
              label={t("appearance.softProof")}
              on={branding.softProof ?? false}
              disabled
              title={t("nav.unavailable")}
            />
            <Switch
              label={t("appearance.clientsTheme")}
              on={branding.clientsMayChangeTheme ?? false}
              disabled
              title={t("nav.unavailable")}
            />
          </ul>
        </div>

        <div className={styles.column}>
          <h2 className={styles.label}>{t("appearance.branding")}</h2>
          <div className={styles.brand}>
            <div className={styles.logo} aria-hidden="true">
              {logoLines(draft.studioName).map((line) => (
                <span key={line}>{line}</span>
              ))}
            </div>
            <div className={styles.fields}>
              <label className={styles.field}>
                <span>{t("appearance.studioName")}</span>
                <input
                  className={styles.name}
                  value={draft.studioName}
                  maxLength={80}
                  onChange={(e) => set({ studioName: e.currentTarget.value })}
                />
              </label>
              <div className={styles.field}>
                <span>{t("appearance.accent")}</span>
                <label className={styles.swatch} style={{ background: accent }}>
                  <input
                    type="color"
                    value={accent.toLowerCase()}
                    aria-label={t("appearance.accent")}
                    onChange={(e) =>
                      set({ accentColor: chosenAccent(draft.theme, e.currentTarget.value) })
                    }
                  />
                </label>
                <span className={styles.hint}>{t("appearance.accentHint", { color: accent })}</span>
              </div>
            </div>
          </div>
        </div>
      </div>

      <div className={styles.actions}>
        <button type="submit" className={styles.save} disabled={state === "saving"}>
          {t("appearance.save")}
        </button>
        <a
          className={styles.previewLink}
          href={previewHref({ theme: draft.theme, accent, studioName: draft.studioName })}
          target="_blank"
          rel="noopener"
        >
          {t("appearance.preview")}
          <span aria-hidden="true">{" \u2197"}</span>
        </a>
        <p className={styles.previewNote}>{t("appearance.previewNote")}</p>
        <p className={styles.status} role="status">
          {state === "saved"
            ? t("appearance.saved")
            : state === "forbidden"
              ? t("appearance.forbidden")
              : state === "failed"
                ? t("appearance.failed")
                : ""}
        </p>
      </div>
    </form>
  );
}

/** The four looks to choose from, as cards. Used for the galleries (screen 16) and for a user's own pages (27). */
export function ThemePicker({ value, onPick }: { value: Theme; onPick: (theme: Theme) => void }) {
  const t = useT();
  return (
    <div className={styles.themes} role="radiogroup" aria-label={t("appearance.theme")}>
      {themes.map((theme) => (
        <ThemeCard key={theme} theme={theme} on={value === theme} onPick={() => onPick(theme)} />
      ))}
    </div>
  );
}

const cards: Record<Theme, string> = {
  dark: styles.dark!,
  light: styles.light!,
  "light-gray": styles.gray!,
  maritime: styles.maritime!,
};

function ThemeCard({ theme, on, onPick }: { theme: Theme; on: boolean; onPick: () => void }) {
  const t = useT();
  return (
    <label className={`${styles.card} ${cards[theme]} ${on ? styles.cardOn : ""}`}>
      <input
        type="radio"
        name="theme"
        className={styles.radio}
        checked={on}
        onChange={onPick}
        aria-label={t(`appearance.theme.${theme}`)}
      />
      <span className={styles.preview} aria-hidden="true">
        <span className={styles.photo} />
      </span>
      <span className={styles.cardName}>{t(`appearance.theme.${theme}`)}</span>
      <span className={styles.cardText}>{t(`appearance.theme.${theme}.text`)}</span>
    </label>
  );
}

function Switch({
  label,
  on,
  onChange,
  disabled,
  title,
}: {
  label: string;
  on: boolean;
  onChange?: (v: boolean) => void;
  disabled?: boolean;
  title?: string;
}) {
  return (
    <li className={styles.switchRow} title={title}>
      <span>{label}</span>
      <input
        type="checkbox"
        role="switch"
        className={styles.switch}
        checked={on}
        disabled={disabled}
        aria-label={label}
        onChange={(e) => onChange?.(e.currentTarget.checked)}
      />
    </li>
  );
}
