// SPDX-License-Identifier: AGPL-3.0-only
import type { Inbox, InboxItem } from "@/api/types";
import type { Translate } from "@/i18n";
import { avatarColors } from "./people";

export type InboxKind = "comment" | "selection";
export type InboxFilter = "all" | InboxKind;
export const inboxFilters: InboxFilter[] = ["all", "comment", "selection"];

export function parseInboxFilter(v: string | string[] | undefined): InboxFilter {
  const s = Array.isArray(v) ? v[0] : v;
  return inboxFilters.find((f) => f === s) ?? "all";
}

/** The `kind` query of `GET /inbox`. */
export function inboxQuery(filter: InboxFilter): string {
  return filter === "all" ? "" : `&kind=${filter}`;
}

/** The address of a filter: the inbox itself, or its comments or selections. */
export function inboxHref(filter: InboxFilter): string {
  return filter === "all" ? "/inbox" : `/inbox?kind=${filter}`;
}

/** The same colour for the same person on every visit. */
export function personColor(name: string): string {
  let hash = 0;
  for (const ch of name) hash = (hash * 31 + ch.codePointAt(0)!) >>> 0;
  return avatarColors[hash % avatarColors.length]!;
}

/** "Lando C. commented on IMG_0406: “Can we crop tighter?”" or "Leia O. sent a selection of 12 files". */
export function inboxTitle(t: Translate, item: InboxItem): string {
  if (item.kind === "selection") {
    return t("inbox.selection", {
      actor: item.actor,
      files: t.plural("feed.files", item.files ?? 0),
    });
  }
  return t("inbox.comment", {
    actor: item.actor,
    asset: item.assetName ?? t("activity.something"),
    text: item.text ?? "",
  });
}

/** Where Reply leads: the file in the lightbox, where the comments are. */
export function replyHref(item: InboxItem): string {
  return item.assetId ? `/shoots/${item.shootId}/a/${item.assetId}` : `/shoots/${item.shootId}`;
}

/** The inbox without one item, with its numbers brought down. A filter keeps only its own kind. */
export function withoutItem(inbox: Inbox, id: string): Inbox {
  const gone = inbox.items.find((i) => i.id === id);
  if (!gone) return inbox;
  const comments = inbox.counts.comments - (gone.kind === "comment" ? 1 : 0);
  const selections = inbox.counts.selections - (gone.kind === "selection" ? 1 : 0);
  return {
    items: inbox.items.filter((i) => i.id !== id),
    counts: { all: comments + selections, comments, selections },
  };
}

/**
 * Where Open selection leads: the shoot with the files that client marked, and when they sent it. Without the
 * sender (an old entry) it is the whole shoot.
 */
export function selectionHref(item: InboxItem): string {
  const base = `/shoots/${item.shootId}`;
  if (!item.clientId) return base;
  const p = new URLSearchParams({ f: `client-${item.clientId}`, sent: item.at });
  return `${base}?${p.toString()}`;
}
