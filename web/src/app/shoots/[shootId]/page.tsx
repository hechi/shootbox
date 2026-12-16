// SPDX-License-Identifier: AGPL-3.0-only
import { ApiError, apiGet } from "@/api/server";
import type { AssetPage, EventPage, Shoot, ShootLookView, User, ViewerList } from "@/api/types";
import { Gallery } from "@/components/gallery/Gallery";
import { LiveRefresh } from "@/components/gallery/LiveRefresh";
import { getT } from "@/i18n/server";
import { mayArchive } from "@/lib/archive";
import { mayManageFiles } from "@/lib/files";
import { assetQuery, parseGalleryQuery } from "@/lib/gallery";
import { badgeOf } from "@/lib/shootCard";
import type { Metadata } from "next";
import { notFound } from "next/navigation";

type Props = {
  params: Promise<{ shootId: string }>;
  searchParams: Promise<Record<string, string | string[] | undefined>>;
};

const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

/** Team members who see every shoot have collections; the others get a 403 and no "+" on the photos. */
async function mayCollect(): Promise<boolean> {
  try {
    await apiGet("/collections");
    return true;
  } catch (e) {
    if (e instanceof ApiError && e.status === 403) return false;
    throw e;
  }
}

/** Whether the gallery sets a look of its own. A failure only hides the "Custom" mark. */
async function hasOwnLook(shootId: string): Promise<boolean> {
  try {
    const { look } = await apiGet<ShootLookView>(`/shoots/${shootId}/look`);
    return Object.values(look).some((v) => v !== null && v !== undefined);
  } catch {
    return false;
  }
}

async function load<T>(path: string): Promise<T> {
  try {
    return await apiGet<T>(path);
  } catch (e) {
    if (e instanceof ApiError && (e.status === 404 || e.status === 403)) notFound();
    throw e;
  }
}

export async function generateMetadata({ params }: Props): Promise<Metadata> {
  const { shootId } = await params;
  if (!uuid.test(shootId)) return {};
  const shoot = await load<Shoot>(`/shoots/${shootId}`);
  return { title: shoot.name };
}

export default async function ShootPage({ params, searchParams }: Props) {
  const { shootId } = await params;
  if (!uuid.test(shootId)) notFound();
  const search = await searchParams;
  const query = parseGalleryQuery(search);
  const sent = Array.isArray(search.sent) ? search.sent[0] : search.sent;
  const api = assetQuery(query);
  const [t, shoot, page, viewers, activity, me, canCollect, lookCustom] = await Promise.all([
    getT(),
    load<Shoot>(`/shoots/${shootId}`),
    load<AssetPage>(`/shoots/${shootId}/assets?${api}`),
    load<ViewerList>(`/shoots/${shootId}/viewers`),
    load<EventPage>(`/shoots/${shootId}/activity?actor=clients&limit=2`),
    load<User>("/me"),
    mayCollect(),
    hasOwnLook(shootId),
  ]);
  return (
    <>
      <Gallery
        t={t}
        shoot={{
          id: shoot.id,
          name: shoot.name,
          badge: badgeOf({ ...shoot, stats: undefined }),
          mode: shoot.mode,
          tools: shoot.enabledTools,
        }}
        query={query}
        apiQuery={api}
        page={page}
        viewers={viewers.items.map((v) => v.name)}
        activity={activity.items}
        sentAt={sent}
        canCollect={canCollect}
        canArchive={mayArchive(me.role) && shoot.status !== "archived"}
        canManage={mayManageFiles(me.role)}
        lookCustom={lookCustom}
      />
      <LiveRefresh shootId={shoot.id} />
    </>
  );
}
