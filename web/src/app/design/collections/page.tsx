// SPDX-License-Identifier: AGPL-3.0-only
import { AppShell } from "@/components/AppShell";
import { Collections } from "@/components/collections/Collections";
import { getT } from "@/i18n/server";
import { collectionsFixture as f } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The collections with the data of the reference screen 23, to compare the layout with the picture. */
export default async function DesignCollections() {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  const t = await getT();
  return (
    <AppShell t={t} active="collections" unread={7} inbox={5}>
      <Collections items={f.items} now={f.now} covers={f.covers} />
    </AppShell>
  );
}
