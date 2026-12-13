// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { MessageKey } from "@/i18n";
import type { Theme, User, UserAppearance } from "@/api/types";
import { useT } from "@/i18n/provider";
import { defaultAccent } from "@/lib/brand";
import { useRouter } from "next/navigation";
import { useState, type FormEvent } from "react";
import { ThemePicker } from "../appearance/Appearance";
import styles from "./Profile.module.css";

type Save = "idle" | "saving" | "saved" | "failed";
type Draft = { theme: Theme; accentColor: string | null };

const draftOf = (a: UserAppearance): Draft => ({
  theme: a.theme,
  accentColor: a.accentColor ?? null,
});

/** What differs from the saved look, as the body of the request. Nothing when nothing changed. */
function changes(saved: Draft, draft: Draft): Partial<UserAppearance> | null {
  const body: Record<string, unknown> = {};
  if (saved.theme !== draft.theme) body.theme = draft.theme;
  if (saved.accentColor !== draft.accentColor) body.accentColor = draft.accentColor;
  return Object.keys(body).length ? (body as Partial<UserAppearance>) : null;
}

/** Screen 27: who you are, and how ShootBox looks for you. It is not what clients see on share links. */
export function Profile({
  user,
  appearance,
}: {
  user: Pick<User, "displayName" | "email" | "role">;
  appearance: UserAppearance;
}) {
  const t = useT();
  const router = useRouter();
  const [saved, setSaved] = useState<Draft>(() => draftOf(appearance));
  const [draft, setDraft] = useState<Draft>(saved);
  const [state, setState] = useState<Save>("idle");
  const accent = draft.accentColor ?? defaultAccent[draft.theme];
  const set = (patch: Partial<Draft>) => {
    setDraft((d) => ({ ...d, ...patch }));
    setState("idle");
  };
  const initials = user.displayName
    .split(/\s+/)
    .filter(Boolean)
    .slice(0, 2)
    .map((w) => w[0]!.toUpperCase())
    .join("");

  const save = async (e: FormEvent) => {
    e.preventDefault();
    const body = changes(saved, draft);
    if (!body) {
      setState("saved");
      return;
    }
    setState("saving");
    const res = await fetch("/v1/me/appearance", {
      method: "PUT",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(body),
    }).catch(() => null);
    if (!res?.ok) {
      setState("failed");
      return;
    }
    const next = draftOf((await res.json()) as UserAppearance);
    setSaved(next);
    setDraft(next);
    setState("saved");
    // the pages are drawn on the server with the look: draw this one again
    router.refresh();
  };

  return (
    <form className={styles.page} onSubmit={save}>
      <h1 className={styles.title}>{t("profile.title")}</h1>
      <p className={styles.subtitle}>{t("profile.subtitle")}</p>

      <h2 className={styles.label}>{t("profile.you")}</h2>
      <section className={styles.account}>
        <span className={styles.avatar} aria-hidden="true">
          {initials}
        </span>
        <div className={styles.who}>
          <p className={styles.name}>{user.displayName}</p>
          <p className={styles.meta}>
            {user.email}
            {"   ·   "}
            {t(`role.${user.role}` as MessageKey)}
          </p>
        </div>
      </section>

      <h2 className={`${styles.label} ${styles.spaced}`}>{t("profile.appearance")}</h2>
      <ThemePicker value={draft.theme} onPick={(theme) => set({ theme })} />

      <h2 className={`${styles.label} ${styles.spacedFar}`}>{t("profile.accent")}</h2>
      <div className={styles.accentRow}>
        <span className={styles.accentName}>{t("profile.accent")}</span>
        <label className={styles.swatch} style={{ background: accent }}>
          <input
            type="color"
            value={accent.toLowerCase()}
            aria-label={t("profile.accent")}
            onChange={(e) => set({ accentColor: e.currentTarget.value.toUpperCase() })}
          />
        </label>
        <span className={styles.hint}>
          {draft.accentColor
            ? t("profile.accentOwn", { color: accent })
            : t("profile.accentTheme", {
                color: accent,
                theme: t(`appearance.theme.${draft.theme}`),
              })}
        </span>
        <button
          type="button"
          className={styles.reset}
          disabled={!draft.accentColor}
          onClick={() => set({ accentColor: null })}
        >
          {t("profile.accentReset")}
        </button>
      </div>
      <p className={styles.note}>{t("profile.note")}</p>

      <div className={styles.actions}>
        <button type="submit" className={styles.save} disabled={state === "saving"}>
          {t("profile.save")}
        </button>
        <p className={styles.status} role="status">
          {state === "saved" ? t("profile.saved") : state === "failed" ? t("profile.failed") : ""}
        </p>
      </div>
    </form>
  );
}
