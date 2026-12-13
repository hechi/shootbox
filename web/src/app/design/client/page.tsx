// SPDX-License-Identifier: AGPL-3.0-only
import { BrandScope } from "@/components/brand/BrandScope";
import { ClientGallery } from "@/components/client/ClientGallery";
import { ClientHeader } from "@/components/client/ClientHeader";
import { getT } from "@/i18n/server";
import { defaultAccent, themeOf } from "@/lib/brand";
import { clientFixture as f, phoneClientPage } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The client gallery with the data of the reference screen 07, to compare the layout with the picture. */
export default async function DesignClient({
  searchParams,
}: {
  searchParams: Promise<{ theme?: string; phone?: string }>;
}) {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  const t = await getT();
  const query = await searchParams;
  const theme = themeOf(query.theme);
  const phone = query.phone === "1";
  const page = phone ? phoneClientPage(f.page) : f.page;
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
        page={page}
        apiQuery=""
        gradients={f.gradients}
        showToolsOn={phone ? undefined : f.hovered}
      />
    </BrandScope>
  );
}
