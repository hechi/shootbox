// SPDX-License-Identifier: AGPL-3.0-only
import { ApiError, apiGet } from "@/api/server";
import type { Collection, CollectionAsset } from "@/api/types";
import { AppShell } from "@/components/AppShell";
import { CollectionView } from "@/components/collections/CollectionView";
import { getShell } from "@/lib/shell";
import type { Metadata } from "next";
import { notFound } from "next/navigation";

export const metadata: Metadata = { title: "Collection" };

const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i;

export default async function CollectionPage({
  params,
}: {
  params: Promise<{ collectionId: string }>;
}) {
  const { collectionId } = await params;
  if (!uuid.test(collectionId)) notFound();
  const shell = await getShell();
  let data: [Collection, { items: CollectionAsset[]; nextCursor?: string | null }];
  try {
    data = await Promise.all([
      apiGet<Collection>(`/collections/${collectionId}`),
      apiGet<{ items: CollectionAsset[]; nextCursor?: string | null }>(
        `/collections/${collectionId}/assets?limit=60`,
      ),
    ]);
  } catch (e) {
    if (e instanceof ApiError && (e.status === 404 || e.status === 403)) notFound();
    throw e;
  }
  const [collection, page] = data;
  return (
    <AppShell
      t={shell.t}
      active="collections"
      unread={shell.unread}
      inbox={shell.inbox}
      storage={shell.storage}
      user={shell.user}
    >
      <CollectionView collection={collection} photos={page.items} nextCursor={page.nextCursor} />
    </AppShell>
  );
}
