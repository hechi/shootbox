// SPDX-License-Identifier: AGPL-3.0-only
import type { Member } from "@/api/types";

/** The colors of the round marks in front of the people, in turn. */
export const avatarColors = [
  "var(--accent)",
  "var(--label-purple)",
  "var(--label-green)",
  "var(--label-blue)",
  "var(--label-red)",
] as const;

export const avatarColor = (index: number) => avatarColors[index % avatarColors.length]!;

/** The address of an invitation on this site: the server names its own address, people come in through the web app. */
export function inviteUrl(acceptUrl: string, origin: string): string {
  const path = acceptUrl.match(/\/invite\/[A-Za-z0-9_-]+/)?.[0];
  return path ? `${origin}${path}` : acceptUrl;
}

/** "30 Jan 2027" as the screen writes a day. */
export function formatDay(iso: string | undefined | null): string {
  if (!iso) return "";
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return "";
  return d.toLocaleDateString("en-GB", {
    day: "numeric",
    month: "short",
    year: "numeric",
    timeZone: "UTC",
  });
}

/** What a person's role cell offers: the team's role is plain text; the others can be changed or removed. */
export type RoleCell =
  | { kind: "text" }
  | { kind: "select"; roles: ("collaborator" | "client")[]; remove: "remove" | "withdraw" };

export function roleCell(m: Pick<Member, "kind">): RoleCell {
  switch (m.kind) {
    case "team":
      return { kind: "text" };
    case "member":
      return { kind: "select", roles: ["collaborator", "client"], remove: "remove" };
    case "invited":
      return { kind: "select", roles: ["collaborator", "client"], remove: "withdraw" };
    case "guest":
      // a guest's role is the link's; the guest can only be sent away
      return { kind: "select", roles: [], remove: "remove" };
  }
}

/** The text of the server's code for a refused invitation, as a message key. */
export function inviteErrorKey(code: string | undefined): string {
  switch (code) {
    case "member.email.invalid":
    case "member.is_team":
    case "member.exists":
    case "member.invited":
    case "member.email_taken":
    case "member.guest.unknown":
      return `people.error.${code}`;
    default:
      return "people.error.generic";
  }
}

/** The people in the order of the screen are kept as the server sends them. A changed or new row replaces its own. */
export function putMember(list: Member[], member: Member): Member[] {
  const at = list.findIndex((m) => m.id === member.id);
  if (at < 0) return [...list, member];
  const next = [...list];
  next[at] = member;
  return next;
}
