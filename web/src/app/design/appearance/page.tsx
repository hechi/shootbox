// SPDX-License-Identifier: AGPL-3.0-only
import { Appearance } from "@/components/appearance/Appearance";
import { appearanceFixture } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The appearance settings with the data of the reference screen 16, to compare the layout with the picture. */
export default function DesignAppearance() {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  return <Appearance branding={appearanceFixture} />;
}
