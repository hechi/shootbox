// SPDX-License-Identifier: AGPL-3.0-only
import { ApiError } from "@/api/server";
import { guestGet } from "@/api/guest";
import type { TeamInvitationInfo } from "@/api/types";
import { TeamJoin } from "@/components/team/TeamJoin";
import { getT } from "@/i18n/server";
import type { Metadata } from "next";
import { notFound } from "next/navigation";

const tokenShape = /^[A-Za-z0-9_-]{16,128}$/;

export const metadata: Metadata = { title: "Join the team", referrer: "no-referrer" };

/** The page an invitation to the team by email opens. */
export default async function JoinPage({ params }: { params: Promise<{ token: string }> }) {
  const { token } = await params;
  if (!tokenShape.test(token)) notFound();
  const t = await getT();
  let info: TeamInvitationInfo;
  try {
    info = await guestGet<TeamInvitationInfo>(
      `/team-invitations/${encodeURIComponent(token)}`,
      false,
    );
  } catch (e) {
    if (e instanceof ApiError && e.status === 404) notFound();
    if (e instanceof ApiError && (e.status === 410 || e.status === 429)) {
      return (
        <main
          style={{ maxWidth: 480, margin: "20vh auto", padding: "0 24px", textAlign: "center" }}
        >
          <h1 style={{ fontSize: 24, margin: 0 }}>{t("invite.goneTitle")}</h1>
          <p style={{ color: "var(--text-4)", lineHeight: 1.4 }}>{t("invite.goneText")}</p>
        </main>
      );
    }
    throw e;
  }
  return <TeamJoin token={token} info={info} />;
}
