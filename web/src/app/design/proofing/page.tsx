// SPDX-License-Identifier: AGPL-3.0-only
import { Lightbox } from "@/components/lightbox/Lightbox";
import { lightboxFixture } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The lightbox with the data of the reference screen, to compare the layout with the picture. */
export default async function DesignLightbox({
  searchParams,
}: {
  searchParams: Promise<Record<string, string | string[] | undefined>>;
}) {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  // ?theme=dark|light|light-gray|maritime, ?flag=yes|maybe|no and ?colored=0, to see the flags of screen 31
  const q = await searchParams;
  const one = (v: string | string[] | undefined) => (Array.isArray(v) ? v[0] : v);
  const theme = (["dark", "light", "light-gray", "maritime"] as const).find(
    (x) => x === one(q.theme),
  );
  const flag = (["yes", "maybe", "no"] as const).find((x) => x === one(q.flag));
  const f = lightboxFixture(new Date());
  // screen 14 shows six files, without the fifth
  const strip = [0, 1, 2, 3, 5, 6].map((i) => f.assets[i]!);
  const current = strip[4]!;
  return (
    <Lightbox
      mode="staff"
      api="/v1"
      theme={theme ?? "light-gray"}
      asset={{
        ...current,
        filename: "IMG_0406.jpg",
        width: 960,
        height: 600,
        review: flag
          ? {
              ...current.review,
              mine: { ...current.review?.mine, assetId: current.id, version: 1, flag },
            }
          : current.review,
      }}
      comments={f.comments}
      annotations={[]}
      index={5}
      total={248}
      strip={strip.map((a) => ({ asset: a, href: "#" }))}
      closeHref="#"
      tools={{ coloredFlags: one(q.colored) !== "0" }}
      canDownload
      gradients={f.gradients}
      initialPen
    />
  );
}
