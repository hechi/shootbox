// SPDX-License-Identifier: AGPL-3.0-only
import type { Theme } from "@/api/types";
import { defaultAccent, themeOf } from "@/lib/brand";

export type Preview = { theme: Theme; accent: string; studioName: string };

const hex = /^#[0-9a-fA-F]{6}$/;

/** What the preview page shows, read from its address. Anything unknown or malformed falls back to a default. */
export function previewOf(query: {
  theme?: string | string[];
  accent?: string | string[];
  studio?: string | string[];
}): Preview {
  const one = (v: string | string[] | undefined) => (Array.isArray(v) ? v[0] : v);
  const theme = themeOf(one(query.theme));
  const accent = one(query.accent);
  const studio = one(query.studio)?.trim().slice(0, 80);
  return {
    theme,
    accent: accent && hex.test(accent) ? accent : defaultAccent[theme],
    studioName: studio || "",
  };
}

/** The address of the preview for the choices on the Appearance page. */
export function previewHref(p: Preview): string {
  const q = new URLSearchParams({ theme: p.theme, accent: p.accent, studio: p.studioName });
  return `/settings/appearance/preview?${q.toString()}`;
}
