// SPDX-License-Identifier: AGPL-3.0-only
import { guestGet } from "@/api/guest";
import { ApiError } from "@/api/server";
import type { Revision, ShareGuest } from "@/api/types";
import { BrandScope } from "@/components/brand/BrandScope";
import { LiveRefresh } from "@/components/gallery/LiveRefresh";
import { Lightbox } from "@/components/lightbox/Lightbox";
import { assetQuery, parseGalleryQuery } from "@/lib/gallery";
import { lightboxData } from "@/lib/lightboxData";
import { filterKey } from "@/lib/gallery";
import type { Metadata } from "next";
import { notFound, redirect } from "next/navigation";

type Props = {
  params: Promise<{ token: string; assetId: string }>;
  searchParams: Promise<Record<string, string | string[] | undefined>>;
};

const tokenShape = /^[A-Za-z0-9_-]{16,128}$/;
const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export const metadata: Metadata = { title: "Lightbox", referrer: "no-referrer" };

/** A client's lightbox on a share link. Without a session the client first gives their name on the gallery page. */
export default async function GuestLightbox({ params, searchParams }: Props) {
  const { token, assetId } = await params;
  if (!tokenShape.test(token) || !uuid.test(assetId)) notFound();
  const { filter } = parseGalleryQuery(await searchParams);
  const search = filter.kind === "all" ? "" : `?f=${filterKey(filter)}`;
  let guest: ShareGuest;
  try {
    guest = await guestGet<ShareGuest>(`/share/${token}/me`);
  } catch (e) {
    if (e instanceof ApiError && e.status === 401) redirect(`/s/${token}`);
    if (e instanceof ApiError && (e.status === 404 || e.status === 410)) redirect(`/s/${token}`);
    throw e;
  }
  const tools = guest.permissions;
  let data;
  try {
    data = await lightboxData(
      guestGet,
      guest.shootId,
      assetQuery({ filter, sort: "name" }, 200),
      filter,
      assetId,
      tools,
      assetQuery({ filter: { kind: "video" }, sort: "name" }, 200),
    );
  } catch (e) {
    if (e instanceof ApiError && (e.status === 404 || e.status === 403)) notFound();
    throw e;
  }
  // the versions this client may see: for the bar under a photo
  const revisions =
    data.asset.kind === "photo"
      ? await guestGet<{ items: Revision[] }>(`/assets/${assetId}/revisions`)
          .then((r) => r.items)
          .catch(() => undefined)
      : undefined;
  const href = (id: string) => `/s/${token}/a/${id}${search}`;
  const n = data.neighbours;
  // the last file is followed by the first one
  const nextOf = n.next ?? n.wrapTo;
  const look = guest.branding;
  return (
    <BrandScope theme={look.theme} accent={look.accentColor}>
      <LiveRefresh shootId={guest.shootId} base="/g/v1" />
      <Lightbox
        theme={look.theme}
        canvasBrightness={look.proofingCanvasBrightness}
        showColorProfile={look.showColorProfile}
        mode="guest"
        api="/g/v1"
        asset={data.asset}
        comments={data.comments}
        annotations={data.annotations}
        index={n.index}
        total={n.total}
        strip={n.strip.map((a) => ({ asset: a, href: href(a.id) }))}
        previousHref={n.previous ? href(n.previous.id) : undefined}
        nextHref={nextOf ? href(nextOf.id) : undefined}
        nextWraps={!n.next && n.wrapTo !== null}
        closeHref={`/s/${token}${search}`}
        tools={tools}
        canDownload={tools.downloads === true}
        revisions={revisions}
      />
    </BrandScope>
  );
}
