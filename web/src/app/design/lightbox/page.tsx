// SPDX-License-Identifier: AGPL-3.0-only
import { BrandScope } from "@/components/brand/BrandScope";
import { Lightbox } from "@/components/lightbox/Lightbox";
import { defaultAccent, themeOf } from "@/lib/brand";
import { lightboxFixture } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The lightbox with the data of the reference screen, to compare the layout with the picture. */
export default async function DesignLightbox({
  searchParams,
}: {
  searchParams: Promise<{ theme?: string }>;
}) {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  const f = lightboxFixture(new Date());
  const strip = f.assets.slice(0, 7);
  const current = strip[5]!;
  const theme = themeOf((await searchParams).theme);
  return (
    <BrandScope theme={theme} accent={defaultAccent[theme]}>
      <Lightbox
        mode="staff"
        api="/v1"
        theme={theme}
        asset={{ ...current, filename: "IMG_0406.jpg", width: 960, height: 640 }}
        comments={f.comments}
        annotations={f.annotations}
        index={5}
        total={248}
        strip={strip.map((a) => ({ asset: a, href: "#" }))}
        closeHref="#"
        tools={{}}
        canDownload
        gradients={f.gradients}
        initialPen
      />
    </BrandScope>
  );
}
