// SPDX-License-Identifier: AGPL-3.0-only
import { ApiError, apiBase } from "@/api/server";
import { guestGet } from "@/api/guest";
import type { InvitationInfo, User } from "@/api/types";
import { InviteForm } from "@/components/invite/InviteForm";
import { getT } from "@/i18n/server";
import type { Metadata } from "next";
import { cookies } from "next/headers";
import { notFound } from "next/navigation";

const tokenShape = /^[A-Za-z0-9_-]{16,128}$/;

export const metadata: Metadata = { title: "Invitation", referrer: "no-referrer" };

/** The email of the account that is signed in in this browser, or null. Never sends the visitor to sign in. */
async function signedInAs(): Promise<string | null> {
  const cookie = (await cookies()).toString();
  if (!cookie) return null;
  try {
    const res = await fetch(`${apiBase()}/v1/me`, { headers: { cookie }, cache: "no-store" });
    return res.ok ? ((await res.json()) as User).email : null;
  } catch {
    return null;
  }
}

/** The page an invitation by email opens. */
export default async function InvitePage({ params }: { params: Promise<{ token: string }> }) {
  const { token } = await params;
  if (!tokenShape.test(token)) notFound();
  const t = await getT();
  let info: InvitationInfo;
  try {
    info = await guestGet<InvitationInfo>(`/invitations/${encodeURIComponent(token)}`, false);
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
  return <InviteForm token={token} info={info} signedInAs={await signedInAs()} />;
}
