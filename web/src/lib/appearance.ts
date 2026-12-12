// SPDX-License-Identifier: AGPL-3.0-only
import type { Branding, Theme } from "@/api/types";
import { defaultAccent } from "@/lib/brand";

/** What the screen edits. The accent is null while the organization has chosen none: the theme's own is used. */
export type Draft = {
  theme: Theme;
  accentColor: string | null;
  studioName: string;
  proofingCanvasBrightness: number;
  showColorProfile: boolean;
};

export function draftOf(b: Branding): Draft {
  return {
    theme: b.theme,
    accentColor: b.accentColor ?? null,
    studioName: b.studioName ?? "",
    proofingCanvasBrightness: b.proofingCanvasBrightness ?? 50,
    showColorProfile: b.showColorProfile ?? true,
  };
}

/** The accent that clients see: the chosen one, else the theme's own. */
export function accentOf(d: Pick<Draft, "theme" | "accentColor">): string {
  return (d.accentColor ?? defaultAccent[d.theme]).toUpperCase();
}

/** The body of the request: what differs from what is saved, or null when nothing does. */
export function changes(saved: Draft, now: Draft): Record<string, unknown> | null {
  const out: Record<string, unknown> = {};
  if (now.theme !== saved.theme) out.theme = now.theme;
  if ((now.accentColor ?? null) !== (saved.accentColor ?? null)) out.accentColor = now.accentColor;
  if (now.studioName.trim() !== saved.studioName.trim())
    out.studioName = now.studioName.trim() || null;
  if (now.proofingCanvasBrightness !== saved.proofingCanvasBrightness)
    out.proofingCanvasBrightness = now.proofingCanvasBrightness;
  if (now.showColorProfile !== saved.showColorProfile) out.showColorProfile = now.showColorProfile;
  return Object.keys(out).length ? out : null;
}

/** The accent a color picker chose: the theme's own accent is "none chosen", so it follows the theme from then on. */
export function chosenAccent(theme: Theme, picked: string): string | null {
  const hex = picked.toUpperCase();
  return hex === defaultAccent[theme].toUpperCase() ? null : hex;
}
