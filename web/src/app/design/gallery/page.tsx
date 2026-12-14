// SPDX-License-Identifier: AGPL-3.0-only
import { Gallery } from "@/components/gallery/Gallery";
import { getT } from "@/i18n/server";
import {
  clientSelectionFixture,
  collectionsFixture,
  galleryFixture as f,
} from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The gallery with the data of the reference screen 05, to compare the layout with the picture. */
export default async function DesignGallery({
  searchParams,
}: {
  searchParams: Promise<Record<string, string | string[] | undefined>>;
}) {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  const t = await getT();
  const search = await searchParams;
  const add = search.add === "1";
  const clients = search.clients === "1";
  // the filter of the multi-label design: red and blue switched on
  const labels = search.labels === "1";
  return (
    <Gallery
      t={t}
      shoot={{ ...f.shoot, mode: "collaboration", tools: {} }}
      query={{
        filter: clients
          ? { kind: "clients", client: "c-leia" }
          : labels
            ? { kind: "label", labels: ["red", "blue"] }
            : { kind: "all" },
        sort: "name",
      }}
      apiQuery=""
      page={clients ? clientSelectionFixture(f.page) : f.page}
      sentAt={clients ? "2026-12-12T21:40:00Z" : undefined}
      viewers={f.viewers}
      activity={f.activity}
      gradients={f.gradients}
      initialSelected={f.selected}
      canArchive
      canCollect
      collectPreset={
        add
          ? {
              assetId: f.selected!,
              collections: collectionsFixture.items,
              memberOf: ["c1"],
            }
          : undefined
      }
    />
  );
}
