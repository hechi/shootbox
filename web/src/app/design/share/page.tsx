// SPDX-License-Identifier: AGPL-3.0-only
import { Gallery } from "@/components/gallery/Gallery";
import { getT } from "@/i18n/server";
import { galleryFixture as f, shareFixture } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The gallery with the share dialog open and the data of the reference screen 06. */
export default async function DesignShare({
  searchParams,
}: {
  searchParams: Promise<{ end?: string }>;
}) {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  const t = await getT();
  // screen 44: the question before the link ends
  const end = (await searchParams).end === "1";
  return (
    <Gallery
      t={t}
      shoot={{ ...f.shoot, mode: "collaboration", tools: { annotations: true } }}
      sharePreset={shareFixture.links}
      shareEnd={end}
      shareView="link"
      query={{ filter: { kind: "all" }, sort: "name" }}
      apiQuery=""
      page={f.page}
      viewers={[]}
      activity={[]}
      gradients={f.gradients}
    />
  );
}
