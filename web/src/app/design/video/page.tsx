// SPDX-License-Identifier: AGPL-3.0-only
import { Lightbox } from "@/components/lightbox/Lightbox";
import { videoFixture } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The clip review with the data of the reference screen, to compare the layout with the picture. */
export default function DesignVideo() {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  const f = videoFixture(new Date());
  return (
    <Lightbox
      mode="staff"
      api="/v1"
      theme="dark"
      asset={f.current}
      comments={f.comments}
      annotations={f.annotations}
      index={2}
      total={6}
      strip={f.assets.map((a) => ({ asset: a, href: "#" }))}
      closeHref="#"
      tools={{}}
      // the team's lightbox has the Feedback and Info tabs (screens 18 and 36)
      canEdit
      canDownload
      gradients={f.gradients}
      initialVideo={{ timeMs: 7000, selection: { startMs: 7000, endMs: 9000 }, playing: true }}
    />
  );
}
