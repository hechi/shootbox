// SPDX-License-Identifier: AGPL-3.0-only
import { guestGet } from "@/api/guest";
import { ApiError, apiBase } from "@/api/server";
import type { AssetPage, ShareGuest, SharePublic } from "@/api/types";
import { BrandScope } from "@/components/brand/BrandScope";
import { ClientGallery } from "@/components/client/ClientGallery";
import { ClientHeader } from "@/components/client/ClientHeader";
import { AutoJoin } from "@/components/client/AutoJoin";
import { AutoSwitch } from "@/components/client/AutoSwitch";
import { parsePeople, peopleOf, PEOPLE_COOKIE } from "@/lib/guests";
import { GUEST_COOKIE } from "@/lib/proxy";
import { LiveRefresh } from "@/components/gallery/LiveRefresh";
import { GuestJoin } from "@/components/client/GuestJoin";
import { Presentation } from "@/components/presentation/Presentation";
import { getT } from "@/i18n/server";
import { defaultAccent } from "@/lib/brand";
import { assetQuery, parseGalleryQuery } from "@/lib/gallery";
import type { Metadata } from "next";
import { cookies } from "next/headers";
import { notFound } from "next/navigation";
import type { ReactNode } from "react";

type Props = {
  params: Promise<{ token: string }>;
  searchParams: Promise<Record<string, string | string[] | undefined>>;
};

const tokenShape = /^[A-Za-z0-9_-]{16,128}$/;

export const metadata: Metadata = { referrer: "no-referrer" };

/** Who is on this link: the guest, or null when they still have to give their name. */
async function guestOf(token: string): Promise<ShareGuest | null> {
  try {
    return await guestGet<ShareGuest>(`/share/${token}/me`);
  } catch (e) {
    if (e instanceof ApiError && e.status === 401) return null;
    throw e;
  }
}

/** Whether a client with an account is signed in in this browser: they open the link as that account. */
async function signedInClient(): Promise<boolean> {
  const cookie = (await cookies()).toString();
  if (!cookie.includes("sb_session=")) return false;
  try {
    const res = await fetch(`${apiBase()}/v1/me`, { headers: { cookie }, cache: "no-store" });
    return res.ok && ((await res.json()) as { role?: string }).role === "client";
  } catch {
    return false;
  }
}

export default async function SharePage({ params, searchParams }: Props) {
  const { token } = await params;
  if (!tokenShape.test(token)) notFound();
  const t = await getT();
  let info: SharePublic;
  try {
    info = await guestGet<SharePublic>(`/share/${token}`, false);
  } catch (e) {
    if (e instanceof ApiError && e.status === 404) notFound();
    if (e instanceof ApiError && e.status === 410)
      return <Gone title={t("gone.title")} text={t("gone.text")} />;
    throw e;
  }
  const jar = await cookies();
  const stored = parsePeople(jar.get(PEOPLE_COOKIE)?.value)[token] ?? [];
  const search = await searchParams;
  const someoneElse = search.join === "1";
  const guest = await guestOf(token);
  if (!guest || someoneElse) {
    const join = (
      <GuestJoin
        token={token}
        studioName={info.studioName}
        shootName={info.shootName}
        passwordRequired={info.passwordRequired}
      />
    );
    return (
      <BrandScope theme={info.theme} accent={info.accentColor ?? defaultAccent[info.theme]}>
        {someoneElse ? (
          join
        ) : stored.length > 0 ? (
          // somebody joined this link in this browser before: they go on, the name page only if none is left
          <AutoSwitch token={token} fallback={join} />
        ) : !info.passwordRequired && (await signedInClient()) ? (
          <AutoJoin token={token} fallback={join} />
        ) : (
          join
        )}
      </BrandScope>
    );
  }
  const { filter } = parseGalleryQuery(search);
  const current = jar.get(GUEST_COOKIE)?.value;
  // a client's account has its own name and no list of people
  const people = guest.hasAccount
    ? undefined
    : peopleOf(
        parsePeople(jar.get(PEOPLE_COOKIE)?.value),
        token,
        current ? { token: current, name: guest.displayName } : undefined,
      ).map((p) => ({ name: p.name, current: p.token === current }));
  const api = assetQuery({ filter, sort: "name" });
  const page = await guestGet<AssetPage>(`/shoots/${guest.shootId}/assets?${api}`);
  const look = guest.branding;
  const scoped = (children: ReactNode) => (
    <BrandScope theme={look.theme} accent={look.accentColor}>
      <LiveRefresh shootId={guest.shootId} base="/g/v1" />
      {children}
    </BrandScope>
  );
  if (info.mode === "presentation") {
    return scoped(
      <Presentation
        token={token}
        shootId={guest.shootId}
        studioName={guest.studioName}
        shootName={guest.shootName}
        clientName={guest.clientName}
        shootDate={guest.shootDate}
        coverAssetId={guest.coverAssetId}
        canDownload={guest.permissions.downloads === true}
        page={page}
        apiQuery={api}
      />,
    );
  }
  return scoped(
    <>
      <ClientHeader
        t={t}
        studioName={guest.studioName}
        shootName={guest.shootName}
        guestName={guest.displayName}
        token={token}
        people={people}
      />
      <ClientGallery
        token={token}
        shootId={guest.shootId}
        studioName={guest.studioName}
        tools={guest.permissions}
        filter={filter}
        page={page}
        apiQuery={api}
      />
    </>,
  );
}

function Gone({ title, text }: { title: string; text: string }) {
  return (
    <main style={{ maxWidth: 480, margin: "20vh auto", padding: "0 24px", textAlign: "center" }}>
      <h1 style={{ fontSize: 24, margin: 0 }}>{title}</h1>
      <p style={{ color: "var(--text-4)", lineHeight: 1.4 }}>{text}</p>
    </main>
  );
}
