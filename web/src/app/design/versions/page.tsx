// SPDX-License-Identifier: AGPL-3.0-only
import { VersionHistory } from "@/components/versions/VersionHistory";
import { versionsFixture as f } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The version history with the data of the reference screen 13, to compare the layout with the picture. */
export default function DesignVersions() {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  return (
    <VersionHistory
      shoot={f.shoot}
      asset={f.asset}
      revisions={f.revisions}
      comments={f.comments}
      annotations={f.annotations}
      gradients={f.gradients}
    />
  );
}
