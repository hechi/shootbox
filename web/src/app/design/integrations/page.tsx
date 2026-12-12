// SPDX-License-Identifier: AGPL-3.0-only
import { Integrations } from "@/components/integrations/Integrations";
import { integrationsFixture as f } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The integrations page with the data of the reference screen 15, to compare the layout with the picture. */
export default function DesignIntegrations() {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  return <Integrations keys={f.keys} origin={f.origin} now={f.now} />;
}
