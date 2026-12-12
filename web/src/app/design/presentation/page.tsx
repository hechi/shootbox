// SPDX-License-Identifier: AGPL-3.0-only
import { Presentation } from "@/components/presentation/Presentation";
import { presentationFixture as f } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The presentation with the data of the reference screen 09, to compare the layout with the picture. */
export default function DesignPresentation() {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  return (
    <Presentation
      token="design"
      shootId="summer"
      studioName={f.studioName}
      shootName={f.shootName}
      clientName={f.clientName}
      shootDate={f.shootDate}
      coverAssetId={f.coverAssetId}
      page={f.page}
      apiQuery=""
      gradients={f.gradients}
      canDownload
    />
  );
}
