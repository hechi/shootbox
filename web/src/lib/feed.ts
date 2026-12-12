// SPDX-License-Identifier: AGPL-3.0-only
import type { ActivityEvent } from "@/api/types";
import type { Translate } from "@/i18n";
import { activitySentence } from "./activity";
import { shortName } from "./lightbox";

export type FeedFilter = "everyone" | "me" | "team" | "clients";
export const feedFilters: FeedFilter[] = ["everyone", "me", "team", "clients"];

export function parseFeedFilter(v: string | string[] | undefined): FeedFilter {
  const s = Array.isArray(v) ? v[0] : v;
  return feedFilters.find((f) => f === s) ?? "everyone";
}

/** The `actor` query of `GET /activity`. */
export function feedQuery(filter: FeedFilter): string {
  return filter === "everyone" ? "" : `actor=${filter}`;
}

/** The colour of the dot in front of an entry: one per kind of thing that happened. */
export function feedColor(type: ActivityEvent["type"]): string {
  switch (type) {
    case "review.changed":
    case "revision.approved":
    case "selection.sent":
      return "var(--yes)";
    case "comment.created":
    case "annotation.created":
    case "revision.approval_withdrawn":
      return "var(--no)";
    case "gallery.visited":
    case "share.created":
    case "share.revoked":
      return "var(--accent)";
    case "asset.downloaded":
    case "shoot.downloaded":
    case "delivery.ready":
      return "var(--info)";
    default:
      return "var(--label-purple)";
  }
}

const str = (data: Record<string, unknown> | undefined, key: string) => {
  const v = data?.[key];
  return typeof v === "string" || typeof v === "number" ? String(v) : undefined;
};

/** Team members are named "Rey P." and marked as team; clients keep the name they gave. */
function actorOf(t: Translate, e: ActivityEvent): string {
  const name = e.actor ?? "";
  return e.actorKind === "team" ? t("feed.teamMark", { actor: shortName(name) }) : name;
}

/** What the entry says, with the shoot when it reads well: "Leia O. tagged 3 photos green in Summer campaign". */
export function feedTitle(t: Translate, e: ActivityEvent): { text: string; namesShoot: boolean } {
  const actor = actorOf(t, e);
  const shoot = e.shootName ?? "";
  const count = e.count ?? 1;
  const what =
    count > 1 ? t.plural("feed.files", count) : (str(e.data, "asset") ?? t.plural("feed.files", 1));
  switch (e.type) {
    case "gallery.visited":
      return { text: t("feed.visited", { actor, shoot }), namesShoot: true };
    case "asset.uploaded":
      return { text: t("feed.uploaded", { actor, what, shoot }), namesShoot: true };
    case "asset.downloaded":
      return { text: t("feed.downloaded", { actor, what, shoot }), namesShoot: true };
    case "shoot.downloaded": {
      const files = Number(str(e.data, "files")) || 1;
      return {
        text: t("feed.downloaded", { actor, what: t.plural("feed.files", files), shoot }),
        namesShoot: true,
      };
    }
    case "share.created":
      return { text: t("feed.shared", { actor, shoot }), namesShoot: true };
    case "share.revoked":
      return { text: t("feed.unshared", { actor, shoot }), namesShoot: true };
    default: {
      const sentence = activitySentence(t, { ...e, actor }).replace(/\.$/, "");
      // a comment names its file; the shoot goes to the second line
      if (e.type === "comment.created" || !shoot) return { text: sentence, namesShoot: false };
      return { text: t("feed.in", { sentence, shoot }), namesShoot: true };
    }
  }
}

/** "2 minutes ago", "1 hour ago", "Yesterday", "3 days ago", then the date. */
export function feedTime(t: Translate, iso: string, now: Date = new Date()): string {
  const then = new Date(iso);
  const minutes = Math.floor(Math.max(0, now.getTime() - then.getTime()) / 60_000);
  if (minutes < 1) return t("feed.time.now");
  if (minutes < 60) return t.plural("feed.time.minutes", minutes);
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return t.plural("feed.time.hours", hours);
  const days = Math.floor(hours / 24);
  if (days === 1) return t("feed.time.yesterday");
  if (days < 7) return t.plural("feed.time.days", days);
  return new Intl.DateTimeFormat("en-GB", {
    day: "numeric",
    month: "short",
    year: "numeric",
  }).format(then);
}

/**
 * The second line: when, and what it belongs to. The shoot when the first line does not name it, else "Team" for
 * the team's own work, else how the shoot is shared.
 */
export function feedContext(
  t: Translate,
  e: ActivityEvent,
  modes: Record<string, "collaboration" | "presentation">,
  now?: Date,
): string {
  const when = feedTime(t, e.at, now);
  const { namesShoot } = feedTitle(t, e);
  let where: string | undefined;
  if (!namesShoot) where = e.shootName;
  else if (e.actorKind === "team") where = t("feed.byTeam");
  else {
    const mode = e.shootId ? modes[e.shootId] : undefined;
    where = mode ? t(`feed.mode.${mode}`) : e.shootName;
  }
  return where ? t("feed.context", { when, where }) : when;
}

/** Where an entry leads: the file in the lightbox, else the shoot. */
export function feedHref(e: ActivityEvent): string | undefined {
  if (!e.shootId) return undefined;
  return e.assetId ? `/shoots/${e.shootId}/a/${e.assetId}` : `/shoots/${e.shootId}`;
}
