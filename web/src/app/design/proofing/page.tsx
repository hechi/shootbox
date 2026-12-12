// SPDX-License-Identifier: AGPL-3.0-only
import { Lightbox } from "@/components/lightbox/Lightbox";
import { lightboxFixture } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The lightbox with the data of the reference screen, to compare the layout with the picture. */
export default function DesignLightbox() {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  const f = lightboxFixture(new Date());
  // screen 14 shows six files, without the fifth
  const strip = [0, 1, 2, 3, 5, 6].map((i) => f.assets[i]!);
  const current = strip[4]!;
  return (
    <Lightbox
      mode="staff"
      api="/v1"
      theme="light-gray"
      asset={{ ...current, filename: "IMG_0406.jpg", width: 960, height: 600 }}
      comments={f.comments}
      annotations={[]}
      index={5}
      total={248}
      strip={strip.map((a) => ({ asset: a, href: "#" }))}
      closeHref="#"
      tools={{}}
      canDownload
      gradients={f.gradients}
      initialPen
    />
  );
}
