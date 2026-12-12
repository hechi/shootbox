// SPDX-License-Identifier: AGPL-3.0-only
import type { ApiScope } from "@/api/types";
import type { Translate } from "@/i18n";
import { trayLabels } from "./clientGallery";

export const scopes: ApiScope[] = ["read", "write", "labels"];

/** "read, write, labels", in the order of the scopes. */
export function scopeText(t: Translate, granted: ApiScope[]): string {
  return scopes
    .filter((s) => granted.includes(s))
    .map((s) => t(`int.scope.${s}`))
    .join(", ");
}

/** "2 min ago", "3 h ago", "3 days ago", or "never" for a key nobody has used. */
export function keyTime(
  t: Translate,
  iso: string | null | undefined,
  now: Date = new Date(),
): string {
  if (!iso) return t("int.keys.never");
  const minutes = Math.floor(Math.max(0, now.getTime() - new Date(iso).getTime()) / 60_000);
  if (minutes < 1) return t("int.keys.time.now");
  if (minutes < 60) return t("int.keys.time.min", { count: minutes });
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return t("int.keys.time.hour", { count: hours });
  return t.plural("int.keys.time.day", Math.floor(hours / 24));
}

/** The five color labels and the names they have in Darktable (they are the same). */
export const labelMapping = trayLabels;

/** The lines of the command line card, with the address of this server. */
export function cliLines(origin: string): { text: string; output?: boolean }[] {
  return [
    { text: `$ shootbox login --server ${origin}` },
    { text: "$ shootbox pull summer-campaign --since last" },
    { text: "  12 yes, 5 hearts, 3 stars changed", output: true },
    { text: "$ shootbox push summer-campaign --ratings ./edit.json" },
    { text: "  2 conflicts, resolve with --prefer remote|local", output: true },
  ];
}

/** The address visitors use, from the request headers behind a proxy or not. */
export function originOf(headers: { get(name: string): string | null }): string {
  const host = headers.get("x-forwarded-host") ?? headers.get("host") ?? "localhost";
  const proto =
    headers.get("x-forwarded-proto") ??
    (host.startsWith("localhost") || host.startsWith("127.") ? "http" : "https");
  return `${proto.split(",")[0]?.trim()}://${host.split(",")[0]?.trim()}`;
}
