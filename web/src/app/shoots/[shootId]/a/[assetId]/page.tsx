// SPDX-License-Identifier: AGPL-3.0-only
import { ApiError, apiGet } from "@/api/server";
import { LiveRefresh } from "@/components/gallery/LiveRefresh";
import { Lightbox } from "@/components/lightbox/Lightbox";
import type { AssetPicks, Shoot, User } from "@/api/types";
import { mayManageFiles } from "@/lib/files";
import { assetQuery, gallerySearch, parseGalleryQuery } from "@/lib/gallery";
import { lightboxData } from "@/lib/lightboxData";
import type { Metadata } from "next";
import { notFound } from "next/navigation";

type Props = {
  params: Promise<{ shootId: string; assetId: string }>;
  searchParams: Promise<Record<string, string | string[] | undefined>>;
};

const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export const metadata: Metadata = { title: "Lightbox" };

/** The photographer's lightbox: one file of a shoot, with the gallery's filter and order. */
export default async function StaffLightbox({ params, searchParams }: Props) {
  const { shootId, assetId } = await params;
  if (!uuid.test(shootId) || !uuid.test(assetId)) notFound();
  const query = parseGalleryQuery(await searchParams);
  const search = gallerySearch(query);
  let data;
  let shoot: Shoot;
  let me: User;
  let picks: AssetPicks | undefined;
  try {
    picks = await apiGet<AssetPicks>(`/assets/${assetId}/picks`);
  } catch (e) {
    // the lightbox works without it, a person who may not read the marks sees none
    if (!(e instanceof ApiError)) throw e;
  }
  try {
    data = await lightboxData(
      apiGet,
      shootId,
      assetQuery(query, 200),
      query.filter,
      assetId,
      {},
      assetQuery({ ...query, filter: { kind: "video" } }, 200),
    );
  } catch (e) {
    if (e instanceof ApiError && (e.status === 404 || e.status === 403)) notFound();
    throw e;
  }
  if (data.asset.shootId !== shootId) notFound();
  try {
    [shoot, me] = await Promise.all([apiGet<Shoot>(`/shoots/${shootId}`), apiGet<User>("/me")]);
  } catch (e) {
    if (e instanceof ApiError && (e.status === 404 || e.status === 403)) notFound();
    throw e;
  }
  const href = (id: string) => `/shoots/${shootId}/a/${id}${search}`;
  const n = data.neighbours;
  // the last file is followed by the first one
  const nextOf = n.next ?? n.wrapTo;
  return (
    <>
      <Lightbox
        mode="staff"
        api="/v1"
        asset={data.asset}
        comments={data.comments}
        annotations={data.annotations}
        index={n.index}
        total={n.total}
        strip={n.strip.map((a) => ({ asset: a, href: href(a.id) }))}
        previousHref={n.previous ? href(n.previous.id) : undefined}
        nextHref={nextOf ? href(nextOf.id) : undefined}
        nextWraps={!n.next && n.wrapTo !== null}
        closeHref={`/shoots/${shootId}${search}`}
        // the team has every tool; only the look of the flags is the gallery's
        tools={{ coloredFlags: shoot.enabledTools.coloredFlags }}
        canDownload
        versionsHref={`/shoots/${shootId}/a/${assetId}/versions`}
        clientFeedback={picks}
        canEdit={mayManageFiles(me.role)}
      />
      <LiveRefresh shootId={shootId} />
    </>
  );
}
