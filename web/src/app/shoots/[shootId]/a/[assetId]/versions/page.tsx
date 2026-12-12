// SPDX-License-Identifier: AGPL-3.0-only
import { ApiError, apiGet } from "@/api/server";
import type { Annotation, Asset, Comment, Revision, Shoot } from "@/api/types";
import { LiveRefresh } from "@/components/gallery/LiveRefresh";
import { VersionHistory } from "@/components/versions/VersionHistory";
import type { Metadata } from "next";
import { notFound } from "next/navigation";

type Props = { params: Promise<{ shootId: string; assetId: string }> };

const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export const metadata: Metadata = { title: "Versions" };

/** Screen 13: the versions of one file, for the photographer. */
export default async function VersionsPage({ params }: Props) {
  const { shootId, assetId } = await params;
  if (!uuid.test(shootId) || !uuid.test(assetId)) notFound();
  let data;
  try {
    data = await Promise.all([
      apiGet<Shoot>(`/shoots/${shootId}`),
      apiGet<Asset>(`/assets/${assetId}`),
      apiGet<{ items: Revision[] }>(`/assets/${assetId}/revisions`),
      apiGet<{ items: Comment[] }>(`/assets/${assetId}/comments`),
      apiGet<{ items: Annotation[] }>(`/assets/${assetId}/annotations`),
    ]);
  } catch (e) {
    if (e instanceof ApiError && (e.status === 404 || e.status === 403)) notFound();
    throw e;
  }
  const [shoot, asset, revisions, comments, annotations] = data;
  if (asset.shootId !== shoot.id) notFound();
  return (
    <>
      <VersionHistory
        shoot={{ id: shoot.id, name: shoot.name }}
        asset={asset}
        revisions={revisions.items}
        comments={comments.items}
        annotations={annotations.items}
      />
      <LiveRefresh shootId={shoot.id} />
    </>
  );
}
