// SPDX-License-Identifier: AGPL-3.0-only
import { AppShell } from "@/components/AppShell";
import { Dashboard } from "@/components/Dashboard";
import { getT } from "@/i18n/server";
import { dashboardFixture } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The dashboard with the data of the reference screen, to compare the layout with the picture. */
export default async function DesignDashboard() {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  const t = await getT();
  return (
    <AppShell
      t={t}
      active="shoots"
      unread={0}
      storage={{ usedBytes: 246_000_000_000, quotaBytes: 500_000_000_000 }}
    >
      <Dashboard
        t={t}
        shoots={dashboardFixture.shoots}
        counts={{ all: 24, collaboration: 8, presentation: 12, needsReview: 3 }}
        query={{ filter: "all", q: "", limit: 48 }}
        hasMore={false}
        gradients={dashboardFixture.gradients}
      />
    </AppShell>
  );
}
