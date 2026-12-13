// SPDX-License-Identifier: AGPL-3.0-only
import { AppShell } from "@/components/AppShell";
import { Team } from "@/components/team/Team";
import { getT } from "@/i18n/server";
import { teamFixture } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The team page with the data of the reference screen 20, to compare the layout with the picture. */
export default async function DesignTeam() {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  const t = await getT();
  return (
    <AppShell
      t={t}
      active="team"
      unread={7}
      inbox={5}
      storage={{ usedBytes: 246_000_000_000, quotaBytes: 500_000_000_000 }}
    >
      <Team initial={teamFixture} />
    </AppShell>
  );
}
