// SPDX-License-Identifier: AGPL-3.0-only
import type { Translate } from "@/i18n";

/** "June 2026", in English whatever the browser's language, as the screens show it. */
export function monthYear(iso: string | undefined | null): string | null {
  if (!iso) return null;
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return null;
  return d.toLocaleDateString("en-US", { month: "long", year: "numeric", timeZone: "UTC" });
}

/** "Tatooine Sports  ·  June 2026  ·  248 photos". What is not known is left out. */
export function metaParts(
  t: Translate,
  info: { clientName?: string | null; shootDate?: string | null; photos: number; clips: number },
): string[] {
  const parts: string[] = [];
  if (info.clientName) parts.push(info.clientName);
  const when = monthYear(info.shootDate);
  if (when) parts.push(when);
  if (info.photos > 0)
    parts.push(t.plural("presentation.photos", info.photos, { count: info.photos }));
  if (info.clips > 0) parts.push(t.plural("presentation.clips", info.clips, { count: info.clips }));
  return parts;
}
