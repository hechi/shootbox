// SPDX-License-Identifier: AGPL-3.0-only
import { AppShell } from "@/components/AppShell";
import { Integrations } from "@/components/integrations/Integrations";
import { getT } from "@/i18n/server";
import { integrationsFixture as f } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The integrations page with the data of the reference screen 15, to compare the layout with the picture. */
export default async function DesignIntegrations() {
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
      <Integrations keys={f.keys} origin={f.origin} now={f.now} />
    </AppShell>
  );
}
