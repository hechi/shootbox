// SPDX-License-Identifier: AGPL-3.0-only
import type { InvitationAccepted, InvitationInfo } from "@/api/types";

/** What the invitation page asks for: a new account, a password of an account that exists, or nothing. */
export type InviteMode = "create" | "signIn" | "signedIn";

export function inviteMode(
  info: Pick<InvitationInfo, "accountExists" | "email">,
  signedInAs: string | null,
): InviteMode {
  if (!info.accountExists) return "create";
  return signedInAs && signedInAs.toLowerCase() === info.email.toLowerCase()
    ? "signedIn"
    : "signIn";
}

/** Where the person goes after joining: the gallery for a client, the shoot for a collaborator. */
export function inviteTarget(
  role: InvitationInfo["role"],
  done: Pick<InvitationAccepted, "shootId" | "shareUrl">,
): string {
  if (role === "client" && done.shareUrl) {
    try {
      const url = new URL(done.shareUrl);
      return `${url.pathname}${url.search}`;
    } catch {
      return done.shareUrl;
    }
  }
  return `/shoots/${done.shootId}`;
}
