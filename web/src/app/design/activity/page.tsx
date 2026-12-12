// SPDX-License-Identifier: AGPL-3.0-only
import { ActivityFeed } from "@/components/activity/ActivityFeed";
import { AppShell } from "@/components/AppShell";
import { getT } from "@/i18n/server";
import { activityFixture as f } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The activity feed with the data of the reference screen 11, to compare the layout with the picture. */
export default async function DesignActivity() {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  const t = await getT();
  return (
    <AppShell t={t} active="activity" unread={7}>
      <ActivityFeed page={f.page} filter="everyone" modes={f.modes} now={f.now} />
    </AppShell>
  );
}
