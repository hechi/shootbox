// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { Branding, ShootLookView, Theme } from "@/api/types";
import { useT } from "@/i18n/provider";
import { defaultAccent, themes } from "@/lib/brand";
import {
  accentTextOk,
  draftOfLook,
  effectiveLook,
  emptyLook,
  isEmptyLook,
  isOwn,
  lookChanges,
  type LookDraft,
} from "@/lib/galleryLook";
import { previewHref } from "@/lib/preview";
import { useRouter } from "next/navigation";
import { useEffect, useRef, useState, type FormEvent } from "react";
import styles from "./GalleryLook.module.css";

type Load = { kind: "loading" } | { kind: "failed" } | { kind: "ready"; view: ShootLookView };

/**
 * The row "Gallery look" in the left panel of a gallery, and the dialog it opens (screen 45): what this gallery
 * sets for itself on top of the studio's look.
 */
export function GalleryLookEntry({
  shootId,
  custom = false,
  initialOpen = false,
  preset,
}: {
  shootId: string;
  /** The gallery has a look of its own. */
  custom?: boolean;
  initialOpen?: boolean;
  /** The look to start from, for design checks. */
  preset?: ShootLookView;
}) {
  const t = useT();
  const [open, setOpen] = useState(initialOpen);
  const [isCustom, setIsCustom] = useState(custom);
  return (
    <>
      <button type="button" className={styles.row} onClick={() => setOpen(true)}>
        <span>{t("gallery.look.open")}</span>{" "}
        {isCustom ? <span className={styles.custom}>{t("gallery.look.custom")}</span> : null}
      </button>
      {open ? (
        <LookDialog
          shootId={shootId}
          preset={preset}
          onClose={() => setOpen(false)}
          onSaved={(look) => setIsCustom(!isEmptyLook(draftOfLook(look)))}
        />
      ) : null}
    </>
  );
}

function LookDialog({
  shootId,
  preset,
  onClose,
  onSaved,
}: {
  shootId: string;
  preset?: ShootLookView;
  onClose: () => void;
  onSaved: (look: ShootLookView["look"]) => void;
}) {
  const t = useT();
  const dialog = useRef<HTMLDialogElement>(null);
  const [load, setLoad] = useState<Load>(
    preset ? { kind: "ready", view: preset } : { kind: "loading" },
  );

  useEffect(() => {
    dialog.current?.showModal();
  }, []);

  useEffect(() => {
    if (preset) return;
    let alive = true;
    fetch(`/v1/shoots/${shootId}/look`)
      .then(async (res) => {
        if (!res.ok) throw new Error(String(res.status));
        const view = (await res.json()) as ShootLookView;
        if (alive) setLoad({ kind: "ready", view });
      })
      .catch(() => alive && setLoad({ kind: "failed" }));
    return () => {
      alive = false;
    };
  }, [shootId, preset]);

  const close = () => {
    dialog.current?.close();
    onClose();
  };

  return (
    <dialog
      ref={dialog}
      className={styles.dialog}
      aria-labelledby="look-title"
      onCancel={close}
      onClose={onClose}
    >
      <button type="button" className={styles.x} onClick={close} aria-label={t("look.close")}>
        ×
      </button>
      {load.kind === "ready" ? (
        <LookForm shootId={shootId} view={load.view} onSaved={onSaved} />
      ) : (
        <>
          <h2 id="look-title" className={styles.title}>
            {t("look.title")}
          </h2>
          <p className={styles.status} role="status">
            {t(load.kind === "failed" ? "look.loadFailed" : "look.loading")}
          </p>
        </>
      )}
    </dialog>
  );
}

type Save = "idle" | "saving" | "saved" | "failed";

function LookForm({
  shootId,
  view,
  onSaved,
}: {
  shootId: string;
  view: ShootLookView;
  onSaved: (look: ShootLookView["look"]) => void;
}) {
  const t = useT();
  const router = useRouter();
  const studio: Branding = view.studio;
  const [saved, setSaved] = useState<LookDraft>(() => draftOfLook(view.look));
  const [draft, setDraft] = useState<LookDraft>(saved);
  // the accent as typed, while it is being typed; null shows the accent of the draft
  const [accentText, setAccentText] = useState<string | null>(null);
  const [state, setState] = useState<Save>("idle");
  const now = effectiveLook(draft, studio, view.shootName);
  const studioNow = effectiveLook(emptyLook, studio, view.shootName);
  const followAccent = (
    studio.accentColor ?? defaultAccent[draft.theme ?? studio.theme]
  ).toUpperCase();
  const accentBad = accentText !== null && !accentTextOk(accentText);
  const set = (patch: Partial<LookDraft>) => {
    setDraft((d) => ({ ...d, ...patch }));
    setState("idle");
  };

  const typeAccent = (text: string) => {
    setAccentText(text);
    if (!accentTextOk(text)) return;
    const hex = text.trim().toUpperCase();
    set({ accentColor: hex === "" || hex === followAccent ? null : hex });
  };

  const save = async (e: FormEvent) => {
    e.preventDefault();
    if (accentBad) return;
    const body = lookChanges(saved, draft);
    if (!body) {
      setState("saved");
      return;
    }
    setState("saving");
    const res = await fetch(`/v1/shoots/${shootId}/look`, {
      method: "PUT",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(body),
    }).catch(() => null);
    if (!res?.ok) {
      setState("failed");
      return;
    }
    const next = (await res.json()) as ShootLookView;
    const nextDraft = draftOfLook(next.look);
    setSaved(nextDraft);
    setDraft(nextDraft);
    setAccentText(null);
    setState("saved");
    onSaved(next.look);
    router.refresh();
  };

  const accent = now.accent;
  const own = {
    title: draft.galleryTitle.trim() !== "" && draft.galleryTitle.trim() !== view.shootName,
    name: draft.studioName.trim() !== "" && draft.studioName.trim() !== studioNow.studioName,
    theme: isOwn(draft.theme, studio.theme),
    accent: draft.accentColor !== null,
    brightness: isOwn(draft.proofingCanvasBrightness, studioNow.brightness),
    icc: isOwn(draft.showColorProfile, studioNow.showColorProfile),
  };

  return (
    <form onSubmit={save}>
      <p className={styles.context}>{view.shootName}</p>
      <h2 id="look-title" className={styles.title}>
        {t("look.title")}
      </h2>
      <p className={styles.subtitle}>{t("look.subtitle")}</p>

      <div className={styles.pair}>
        <div>
          <Label
            htmlFor="look-title-input"
            text={t("look.galleryTitle")}
            tag={own.title ? t("look.own") : t("look.fromShoot")}
            own={own.title}
          />
          <input
            id="look-title-input"
            className={styles.field}
            value={draft.galleryTitle}
            placeholder={view.shootName}
            maxLength={200}
            onChange={(e) => set({ galleryTitle: e.currentTarget.value })}
          />
          <p className={styles.hint}>{t("look.galleryTitleHint")}</p>
        </div>
        <div>
          <Label
            htmlFor="look-studio"
            text={t("look.studioName")}
            tag={own.name ? t("look.own") : t("look.fromStudio")}
            own={own.name}
          />
          <input
            id="look-studio"
            className={styles.field}
            value={draft.studioName}
            placeholder={studioNow.studioName}
            maxLength={80}
            onChange={(e) => set({ studioName: e.currentTarget.value })}
          />
          <p className={styles.hint}>{t("look.studioNameHint", { name: studioNow.studioName })}</p>
        </div>
      </div>

      <div className={styles.themeBlock}>
        <Label
          text={t("look.theme")}
          tag={own.theme ? t("look.own") : t("look.fromStudio")}
          own={own.theme}
        />
        <div className={styles.themes} role="radiogroup" aria-label={t("look.theme")}>
          <ThemeTile
            kind="studio"
            studioTheme={studio.theme}
            on={draft.theme === null}
            onPick={() => set({ theme: null })}
          />
          {themes.map((theme) => (
            <ThemeTile
              key={theme}
              kind={theme}
              studioTheme={studio.theme}
              on={draft.theme === theme}
              onPick={() => set({ theme })}
            />
          ))}
        </div>
      </div>

      <div className={styles.pair}>
        <div>
          <Label
            htmlFor="look-accent"
            text={t("look.accent")}
            tag={own.accent ? t("look.own") : t("look.fromStudio")}
            own={own.accent}
          />
          <div className={`${styles.field} ${styles.accentField}`}>
            <label className={styles.swatch} style={{ background: accent }}>
              <input
                type="color"
                value={accent.toLowerCase()}
                aria-label={t("look.accent")}
                onChange={(e) => typeAccent(e.currentTarget.value)}
              />
            </label>
            <input
              id="look-accent"
              className={styles.accentText}
              value={accentText ?? now.accent}
              maxLength={7}
              aria-invalid={accentBad}
              onChange={(e) => typeAccent(e.currentTarget.value)}
            />
            {own.accent ? (
              <button
                type="button"
                className={styles.inline}
                onClick={() => {
                  setAccentText(null);
                  set({ accentColor: null });
                }}
              >
                {t("look.useStudioAccent")}
              </button>
            ) : (
              <span className={styles.inlineText}>{t("look.studioAccent")}</span>
            )}
          </div>
          <p className={`${styles.hint} ${accentBad ? styles.bad : ""}`}>
            {accentBad ? t("look.accentInvalid") : t("look.accentHint")}
          </p>
        </div>
        <div>
          <Label
            htmlFor="look-brightness"
            text={t("look.brightness")}
            tag={own.brightness ? t("look.own") : t("look.fromStudio")}
            own={own.brightness}
            upper
          />
          <div className={styles.slider}>
            <input
              id="look-brightness"
              type="range"
              min={0}
              max={100}
              value={now.brightness}
              style={{ "--fill": `${now.brightness}%` } as React.CSSProperties}
              onChange={(e) => {
                const n = Number(e.currentTarget.value);
                set({ proofingCanvasBrightness: n === studioNow.brightness ? null : n });
              }}
            />
            <output htmlFor="look-brightness">{now.brightness}</output>
          </div>
          <p className={styles.hint}>{t("look.brightnessHint")}</p>
        </div>
      </div>

      <div className={styles.iccRow}>
        <label htmlFor="look-icc">{t("look.icc")}</label>
        <input
          id="look-icc"
          type="checkbox"
          role="switch"
          className={styles.switch}
          checked={now.showColorProfile}
          onChange={(e) => {
            const v = e.currentTarget.checked;
            set({ showColorProfile: v === studioNow.showColorProfile ? null : v });
          }}
        />
      </div>
      <p className={styles.hint}>
        {t(own.icc ? "look.iccStudio" : "look.iccFromStudio", {
          state: t(studioNow.showColorProfile ? "look.on" : "look.off"),
        })}
      </p>

      <div className={styles.footer}>
        <button
          type="button"
          className={styles.reset}
          disabled={isEmptyLook(draft) && accentText === null}
          onClick={() => {
            setDraft(emptyLook);
            setAccentText(null);
            setState("idle");
          }}
        >
          {t("look.reset")}
        </button>
        <p className={styles.result} role="status">
          {state === "saved" ? t("look.saved") : state === "failed" ? t("look.failed") : ""}
        </p>
        <a
          className={styles.preview}
          href={previewHref({
            theme: now.theme,
            accent: now.accent,
            studioName: now.studioName,
          })}
          target="_blank"
          rel="noopener"
        >
          {t("look.preview")}
          <span aria-hidden="true">{" \u2197"}</span>
        </a>
        <button type="submit" className={styles.save} disabled={state === "saving" || accentBad}>
          {t("look.save")}
        </button>
      </div>
    </form>
  );
}

function Label({
  text,
  tag,
  own,
  htmlFor,
  upper,
}: {
  text: string;
  tag: string;
  own: boolean;
  htmlFor?: string;
  upper?: boolean;
}) {
  const Tag = htmlFor ? "label" : "h3";
  return (
    <div className={styles.labelRow}>
      <Tag
        className={`${styles.label} ${upper ? styles.upper : ""}`}
        {...(htmlFor ? { htmlFor } : {})}
      >
        {text}
      </Tag>
      <span className={own ? styles.tagOwn : styles.tag}>{tag}</span>
    </div>
  );
}

const tiles: Record<Theme | "studio", string> = {
  studio: styles.studio!,
  dark: styles.dark!,
  light: styles.light!,
  "light-gray": styles.gray!,
  maritime: styles.maritime!,
};

/** The colors of the small preview inside a tile. */
const previews: Record<Theme, string> = {
  dark: styles.pDark!,
  light: styles.pLight!,
  "light-gray": styles.pGray!,
  maritime: styles.pMaritime!,
};

function ThemeTile({
  kind,
  studioTheme,
  on,
  onPick,
}: {
  kind: Theme | "studio";
  studioTheme: Theme;
  on: boolean;
  onPick: () => void;
}) {
  const t = useT();
  const name = kind === "studio" ? t("look.theme.studio") : t(`look.theme.${kind}`);
  const text =
    kind === "studio"
      ? t("look.theme.studio.text", { theme: t(`look.theme.${studioTheme}`) })
      : t(`look.theme.${kind}.text`);
  return (
    <label className={`${styles.tile} ${tiles[kind]} ${on ? styles.tileOn : ""}`}>
      <input
        type="radio"
        name="look-theme"
        className={styles.radio}
        checked={on}
        onChange={onPick}
        aria-label={name}
      />
      {/* "Studio default" shows the look it stands for */}
      <span
        className={`${styles.tilePreview} ${previews[kind === "studio" ? studioTheme : kind]}`}
        aria-hidden="true"
      >
        <span className={styles.tilePhoto} />
      </span>
      <span className={styles.tileName}>{name}</span>
      <span className={styles.tileText}>{text}</span>
    </label>
  );
}
