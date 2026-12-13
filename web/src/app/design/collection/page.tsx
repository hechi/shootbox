// SPDX-License-Identifier: AGPL-3.0-only
import { AppShell } from "@/components/AppShell";
import { CollectionView } from "@/components/collections/CollectionView";
import { getT } from "@/i18n/server";
import { collectionFixture as f } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** One collection with the data of the reference screen 24, to compare the layout with the picture. */
export default async function DesignCollection() {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  const t = await getT();
  return (
    <AppShell t={t} active="collections" unread={7} inbox={5}>
      <CollectionView collection={f.collection} photos={f.photos} covers={f.covers} />
    </AppShell>
  );
}
