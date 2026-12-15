// SPDX-License-Identifier: AGPL-3.0-only
import { BrandScope } from "@/components/brand/BrandScope";
import { Lightbox } from "@/components/lightbox/Lightbox";
import { defaultAccent, themeOf } from "@/lib/brand";
import {
  clientFeedbackFixture,
  lightboxFixture,
  clientVersionsFixture,
  infoAsset,
} from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The lightbox with the data of the reference screen, to compare the layout with the picture. */
export default async function DesignLightbox({
  searchParams,
}: {
  searchParams: Promise<{
    theme?: string;
    size?: string;
    versions?: string;
    clients?: string;
    hidden?: string;
    info?: string;
    caption?: string;
  }>;
}) {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  const f = lightboxFixture(new Date());
  const strip = f.assets.slice(0, 7);
  const current = strip[5]!;
  const query = await searchParams;
  const theme = themeOf(query.theme);
  // the shape of the photo, for the phone screen: 390 by 440
  const phone = query.size !== undefined;
  const [width, height] = (query.size ?? "960x640").split("x").map(Number);
  return (
    <BrandScope theme={theme} accent={defaultAccent[theme]}>
      <Lightbox
        mode="staff"
        api="/v1"
        theme={theme}
        asset={{
          ...current,
          filename: "IMG_0406.jpg",
          width: width || 960,
          height: height || 640,
          ...(query.info ? infoAsset : {}),
          // screen 26 with the caption the team wrote
          ...(query.caption ? { caption: infoAsset.caption } : {}),
        }}
        comments={f.comments}
        annotations={phone ? [] : f.annotations}
        index={5}
        total={248}
        strip={strip.map((a) => ({ asset: a, href: "#" }))}
        closeHref="#"
        tools={{}}
        canDownload
        gradients={f.gradients}
        // screen 32: the scribbles left off, and so the pen off too
        initialPen={!phone && !query.hidden}
        initialHideScribbles={query.hidden !== undefined}
        revisions={query.versions ? clientVersionsFixture : undefined}
        clientFeedback={query.clients ? clientFeedbackFixture : undefined}
        // screen 36: the Info tab, with a new name being typed; screen 26 is a client's view, without it
        canEdit={!query.versions}
        initialTab={query.info ? "info" : "feedback"}
        infoPreset={query.info ? { stem: "pier_golden_hour" } : undefined}
      />
    </BrandScope>
  );
}
