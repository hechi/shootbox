// SPDX-License-Identifier: AGPL-3.0-only
import { apiBase } from "@/api/server";
import type { Theme, UserAppearance } from "@/api/types";
import { ACCOUNT_COOKIE } from "@/lib/proxy";
import { onAccent, themeOf } from "@/lib/brand";
import { cookies } from "next/headers";
import type { CSSProperties } from "react";

export type Look = { theme: Theme; accentColor?: string | null };

export const defaultLook: Look = { theme: "dark" };

/**
 * How ShootBox looks for the person signed in: their own choice from the profile (screen 27). Without a session, or when
 * the server does not answer, it is the default look. It never fails a page. Galleries for clients ignore it: a
 * `BrandScope` below sets their own theme and accent.
 */
export async function getLook(): Promise<Look> {
  const jar = await cookies();
  if (!jar.has(ACCOUNT_COOKIE)) return defaultLook;
  try {
    const res = await fetch(`${apiBase()}/v1/me/appearance`, {
      headers: { cookie: jar.toString(), accept: "application/json" },
      cache: "no-store",
    });
    if (!res.ok) return defaultLook;
    const a = (await res.json()) as UserAppearance;
    return { theme: themeOf(a.theme), accentColor: a.accentColor ?? null };
  } catch {
    return defaultLook;
  }
}

/** The accent a person chose, as the tokens that use it. None chosen: the theme's own accent stays. */
export function lookStyle(look: Look): CSSProperties | undefined {
  if (!look.accentColor) return undefined;
  return {
    "--accent": look.accentColor,
    "--on-accent": onAccent(look.accentColor),
  } as CSSProperties;
}
