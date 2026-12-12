// SPDX-License-Identifier: AGPL-3.0-only
import { BrandScope } from "@/components/brand/BrandScope";
import { ClientGallery } from "@/components/client/ClientGallery";
import { ClientHeader } from "@/components/client/ClientHeader";
import { getT } from "@/i18n/server";
import { defaultAccent, themeOf } from "@/lib/brand";
import { clientFixture as f } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The client gallery with the data of the reference screen 07, to compare the layout with the picture. */
export default async function DesignClient({
  searchParams,
}: {
  searchParams: Promise<{ theme?: string }>;
}) {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  const t = await getT();
  const theme = themeOf((await searchParams).theme);
  return (
    <BrandScope theme={theme} accent={defaultAccent[theme]}>
      <ClientHeader
        t={t}
        studioName={f.studioName}
        shootName={f.shootName}
        guestName={f.guestName}
      />
      <ClientGallery
        token="design"
        shootId="summer"
        studioName={f.studioName}
        tools={{}}
        filter={{ kind: "all" }}
        page={f.page}
        apiQuery=""
        gradients={f.gradients}
        showToolsOn={f.hovered}
      />
    </BrandScope>
  );
}
