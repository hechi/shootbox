// SPDX-License-Identifier: AGPL-3.0-only
import { AppShell } from "@/components/AppShell";
import { Appearance } from "@/components/appearance/Appearance";
import { getT } from "@/i18n/server";
import { appearanceFixture } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The appearance settings with the data of the reference screen 16, to compare the layout with the picture. */
export default async function DesignAppearance() {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  const t = await getT();
  return (
    <AppShell
      t={t}
      active="settings"
      unread={7}
      inbox={5}
      storage={{ usedBytes: 246_000_000_000, quotaBytes: 500_000_000_000 }}
    >
      <Appearance branding={appearanceFixture} />
    </AppShell>
  );
}
