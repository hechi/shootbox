// SPDX-License-Identifier: AGPL-3.0-only
import type { Branding, ShootLook, Theme } from "@/api/types";
import { defaultAccent } from "@/lib/brand";

/**
 * What the dialog of a gallery's look (screen 45) edits. A null (or empty) field follows the studio; the title
 * follows the name of the shoot.
 */
export type LookDraft = {
  galleryTitle: string;
  studioName: string;
  theme: Theme | null;
  accentColor: string | null;
  proofingCanvasBrightness: number | null;
  showColorProfile: boolean | null;
};

export const emptyLook: LookDraft = {
  galleryTitle: "",
  studioName: "",
  theme: null,
  accentColor: null,
  proofingCanvasBrightness: null,
  showColorProfile: null,
};

export function draftOfLook(look: ShootLook): LookDraft {
  return {
    galleryTitle: look.galleryTitle ?? "",
    studioName: look.studioName ?? "",
    theme: look.theme ?? null,
    accentColor: look.accentColor ?? null,
    proofingCanvasBrightness: look.proofingCanvasBrightness ?? null,
    showColorProfile: look.showColorProfile ?? null,
  };
}

/** Nothing is set: the gallery looks like the studio. */
export function isEmptyLook(d: LookDraft): boolean {
  return (
    d.galleryTitle.trim() === "" &&
    d.studioName.trim() === "" &&
    d.theme === null &&
    d.accentColor === null &&
    d.proofingCanvasBrightness === null &&
    d.showColorProfile === null
  );
}

const hex = /^#[0-9a-fA-F]{6}$/;

/** An accent as typed: empty follows the studio, otherwise it has to be a hex color. */
export function accentTextOk(text: string): boolean {
  return text.trim() === "" || hex.test(text.trim());
}

/** The body of the request: what differs from what is saved, or null when nothing does. */
export function lookChanges(saved: LookDraft, now: LookDraft): Record<string, unknown> | null {
  const out: Record<string, unknown> = {};
  if (now.galleryTitle.trim() !== saved.galleryTitle.trim())
    out.galleryTitle = now.galleryTitle.trim() || null;
  if (now.studioName.trim() !== saved.studioName.trim())
    out.studioName = now.studioName.trim() || null;
  if (now.theme !== saved.theme) out.theme = now.theme;
  if ((now.accentColor ?? null) !== (saved.accentColor ?? null)) out.accentColor = now.accentColor;
  if (now.proofingCanvasBrightness !== saved.proofingCanvasBrightness)
    out.proofingCanvasBrightness = now.proofingCanvasBrightness;
  if (now.showColorProfile !== saved.showColorProfile) out.showColorProfile = now.showColorProfile;
  return Object.keys(out).length ? out : null;
}

/** What clients see: the gallery's own value, else the studio's. The accent falls back to the theme's own. */
export function effectiveLook(d: LookDraft, studio: Branding, shootName: string) {
  const theme = d.theme ?? studio.theme;
  return {
    title: d.galleryTitle.trim() || shootName,
    studioName: d.studioName.trim() || (studio.studioName ?? ""),
    theme,
    accent: (d.accentColor ?? studio.accentColor ?? defaultAccent[theme]).toUpperCase(),
    brightness: d.proofingCanvasBrightness ?? studio.proofingCanvasBrightness ?? 50,
    showColorProfile: d.showColorProfile ?? studio.showColorProfile ?? true,
  };
}

/** Whether a field is the gallery's own: it is set, and not just the studio's value again. */
export function isOwn<T>(value: T | null, studio: T | null | undefined): boolean {
  return value !== null && value !== studio;
}
