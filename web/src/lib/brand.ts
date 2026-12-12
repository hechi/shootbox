// SPDX-License-Identifier: AGPL-3.0-only
import type { Theme } from "@/api/types";

export const themes: Theme[] = ["dark", "light", "light-gray", "maritime"];

/** The accent each theme has when the organization chose none. */
export const defaultAccent: Record<Theme, string> = {
  dark: "#FFD84D",
  light: "#FFD84D",
  "light-gray": "#FFD84D",
  maritime: "#4DB8FF",
};

/** Text on the accent: near black on a light accent, white on a dark one (WCAG relative luminance). */
export function onAccent(hex: string): string {
  const m = /^#?([0-9a-f]{6})$/i.exec(hex);
  if (!m) return "#111111";
  const n = parseInt(m[1]!, 16);
  const lin = (v: number) => {
    const c = v / 255;
    return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
  };
  const l = 0.2126 * lin((n >> 16) & 255) + 0.7152 * lin((n >> 8) & 255) + 0.0722 * lin(n & 255);
  // black text has more contrast than white text on anything lighter than about 0.18
  return l > 0.179 ? "#111111" : "#ffffff";
}

/** "HAN SOLO" in two lines for the logo tile: the first word, then the rest. */
export function logoLines(name: string): string[] {
  const words = name.trim().split(/\s+/).filter(Boolean);
  if (words.length < 2) return words.length ? [words[0]!] : [];
  return [words[0]!, words.slice(1).join(" ")];
}

/** A theme from a text, for design checks and addresses: anything unknown is dark. */
export function themeOf(raw: string | undefined): Theme {
  return themes.find((t) => t === raw) ?? "dark";
}
