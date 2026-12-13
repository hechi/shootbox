// SPDX-License-Identifier: AGPL-3.0-only
import type { Role, Shoot } from "@/api/types";
import type { Translate } from "@/i18n";
import { formatDay } from "./people";

/** Only the owner and admins archive a shoot, bring it back, or delete its files. */
export function mayArchive(role: Role | undefined): boolean {
  return role === "owner" || role === "admin";
}

/** The server does not keep the status a shoot had, so it comes back as live as its mode says. */
export function restoredStatus(mode: Shoot["mode"]): "collaborating" | "presenting" {
  return mode === "presentation" ? "presenting" : "collaborating";
}

/** "Tatooine Sports  ·  41 files  ·  Archived 14 Jun 2026". */
export function archiveLine(t: Translate, shoot: Shoot): string {
  const parts = [
    shoot.clientName,
    t.plural("feed.files", shoot.assetCount),
    t("archive.on", { date: formatDay(shoot.updatedAt) }),
  ].filter((p): p is string => Boolean(p));
  return parts.join("  ·  ");
}
