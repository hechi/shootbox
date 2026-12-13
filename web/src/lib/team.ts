// SPDX-License-Identifier: AGPL-3.0-only
import type { TeamMember } from "@/api/types";

export type Role = TeamMember["role"];

/** Who may give which role: an owner gives admin and collaborator, an admin gives collaborator. */
export function mayGrant(mine: Role | undefined, role: Role): boolean {
  if (mine === "owner") return role === "admin" || role === "collaborator";
  if (mine === "admin") return role === "collaborator";
  return false;
}

/** The roles the person who asks may offer when inviting, in the order of the menu. */
export function inviteRoles(mine: Role | undefined): ("collaborator" | "admin")[] {
  return (["collaborator", "admin"] as const).filter((r) => mayGrant(mine, r));
}

/** What a row allows the person who asks to do. Nobody changes an owner or themselves. */
export type RowAccess = { role: boolean; toggle: boolean; withdraw: boolean };

export function rowAccess(
  mine: Role | undefined,
  m: Pick<TeamMember, "role" | "status" | "isYou">,
): RowAccess {
  const may = !m.isYou && m.role !== "owner" && mayGrant(mine, m.role);
  return {
    // the role of someone who has joined can change; a waiting invitation is withdrawn and made again
    role: may && m.status !== "invited",
    toggle: may && m.status !== "invited",
    withdraw: may && m.status === "invited",
  };
}

/** The message key for a refusal of the server. */
export function teamErrorKey(status: number, code: string | undefined): string {
  if (status === 403) return "team.error.forbidden";
  switch (code) {
    case "team.email.invalid":
    case "team.email_taken":
    case "team.invited":
      return `team.error.${code}`;
    default:
      return "team.error.generic";
  }
}

/** The team in the order the server gives it, with a changed or new row in place. */
export function putTeamMember(list: TeamMember[], member: TeamMember): TeamMember[] {
  const at = list.findIndex((m) => m.id === member.id);
  if (at < 0) return [...list, member];
  const next = [...list];
  next[at] = { ...next[at]!, ...member, isYou: next[at]!.isYou };
  return next;
}

/** The address of an invitation to the team on this site: the server names its own address, people come in through the web app. */
export function joinUrl(acceptUrl: string, origin: string): string {
  const path = acceptUrl.match(/\/join\/[A-Za-z0-9_-]+/)?.[0];
  return path ? `${origin}${path}` : acceptUrl;
}
