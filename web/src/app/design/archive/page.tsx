// SPDX-License-Identifier: AGPL-3.0-only
import { Archive } from "@/components/archive/Archive";
import { AppShell } from "@/components/AppShell";
import { getT } from "@/i18n/server";
import { archiveFixture as f } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The archive with the data of the reference screen 22, to compare the layout with the picture. */
export default async function DesignArchive() {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  const t = await getT();
  return (
    <AppShell t={t} active="archive" unread={7} inbox={5}>
      <Archive page={f.page} role="owner" gradients={f.covers} />
    </AppShell>
  );
}
