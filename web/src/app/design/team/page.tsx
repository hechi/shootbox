// SPDX-License-Identifier: AGPL-3.0-only
import { Team } from "@/components/team/Team";
import { teamFixture } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The team page with the data of the reference screen 20, to compare the layout with the picture. */
export default function DesignTeam() {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  return <Team initial={teamFixture} />;
}
