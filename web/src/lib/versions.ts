// SPDX-License-Identifier: AGPL-3.0-only
import type { Comment, Revision } from "@/api/types";
import type { Translate } from "@/i18n";
import { shortName } from "./lightbox";

/** "V3  Retouched", or "V3" for a version without a label. */
export function versionName(t: Translate, r: Pick<Revision, "number" | "label">): string {
  return r.label?.trim()
    ? t("versions.nameLabel", { number: r.number, label: r.label.trim() })
    : t("versions.name", { number: r.number });
}

/** The newest version that is ready: the one the gallery shows. */
export function latestReady(revisions: Revision[]): Revision | undefined {
  return [...revisions].filter((r) => r.state === "ready").sort((a, b) => b.number - a.number)[0];
}

export type VersionStatus =
  | { kind: "approved" }
  | { kind: "awaiting" }
  | { kind: "changes" }
  | { kind: "resolved"; number: number };

/**
 * The pill next to a version. The newest one is approved, awaiting approval, or has changes requested (an open client
 * comment). An earlier one with client comments shows where they were answered. A request answered by the newest
 * version counts as open until the client approves it.
 */
export function statusOf(
  r: Revision,
  revisions: Revision[],
  comments: Comment[],
): VersionStatus | null {
  if (r.approved) return { kind: "approved" };
  const latest = latestReady(revisions);
  if (latest && r.number === latest.number) {
    return r.status === "changes-requested" ? { kind: "changes" } : { kind: "awaiting" };
  }
  const own = comments.filter((c) => (c.revision ?? 1) === r.number && c.authorIsClient);
  if (own.length === 0) return null;
  if (own.some((c) => !c.resolved)) return { kind: "changes" };
  const by = Math.max(...own.map((c) => c.resolvedInRevision ?? 0));
  if (!by || (latest && by === latest.number && !latest.approved)) return { kind: "changes" };
  return { kind: "resolved", number: by };
}

/** "✓ Addresses Leia's comment on V2": the comments a version answers, grouped by the version they were on. */
export function addressesText(t: Translate, r: Revision, comments: Comment[]): string[] {
  const ids = new Set(r.resolvesCommentIds ?? []);
  const answered = comments.filter((c) => ids.has(c.id));
  const byVersion = new Map<number, Comment[]>();
  for (const c of answered) {
    const n = c.revision ?? 1;
    byVersion.set(n, [...(byVersion.get(n) ?? []), c]);
  }
  return [...byVersion.entries()]
    .sort((a, b) => b[0] - a[0])
    .map(([number, list]) => {
      const who = [...new Set(list.map((c) => firstName(c.author)))].join(", ");
      return t.plural("versions.addresses", list.length, { who, number });
    });
}

function firstName(name: string): string {
  return name.trim().split(/\s+/)[0] ?? name;
}

/** "6 Dec". */
export function dayMonth(iso: string): string {
  return new Intl.DateTimeFormat("en-GB", { day: "numeric", month: "short" }).format(new Date(iso));
}

/** The second line of a version card: when, and who (the first one was uploaded with the shoot). */
export function versionByline(t: Translate, r: Revision): string {
  const date = dayMonth(r.createdAt);
  return r.number === 1
    ? t("versions.uploaded", { date })
    : t("versions.by", { date, name: shortName(r.createdBy) });
}

/** The client comments on the newest version that are still open: a new version answers them. */
export function openClientComments(latest: Revision | undefined, comments: Comment[]): string[] {
  if (!latest) return [];
  return comments
    .filter((c) => c.authorIsClient && !c.resolved && (c.revision ?? 1) === latest.number)
    .map((c) => c.id);
}

/** Splits a file into the parts the upload expects. */
export function parts(
  size: number,
  partSize: number,
): { number: number; start: number; end: number }[] {
  const out = [];
  for (let start = 0, n = 1; start < size || (size === 0 && n === 1); start += partSize, n++) {
    out.push({ number: n, start, end: Math.min(size, start + partSize) });
    if (size === 0) break;
  }
  return out;
}
