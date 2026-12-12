// SPDX-License-Identifier: AGPL-3.0-only
import { cookies } from "next/headers";
import { createT, defaultLocale, isLocale, type Translate } from "./index";

/** The language of this request: the one the person chose, else the default. */
export async function getLocale(): Promise<string> {
  const chosen = (await cookies()).get("sb_locale")?.value;
  return isLocale(chosen) ? chosen : defaultLocale;
}

export async function getT(): Promise<Translate> {
  return createT(await getLocale());
}
