// SPDX-License-Identifier: AGPL-3.0-only
import { BrandScope } from "@/components/brand/BrandScope";
import { ClientGallery } from "@/components/client/ClientGallery";
import { ClientHeader } from "@/components/client/ClientHeader";
import { getT } from "@/i18n/server";
import { clientFixture as f } from "@/lib/designFixtures";
import type { Preview } from "@/lib/preview";
import { PreviewBar } from "./PreviewBar";

/** The sample gallery of screen 28. Nothing in it can be used: it is a picture of the client view. */
export async function PreviewView({ look }: { look: Preview }) {
  const t = await getT();
  const studio = look.studioName || f.studioName;
  return (
    <BrandScope theme={look.theme} accent={look.accent}>
      <div inert>
        <ClientHeader t={t} studioName={studio} shootName={f.shootName} guestName={f.guestName} />
        <ClientGallery
          token="preview"
          shootId="summer"
          studioName={studio}
          tools={{}}
          filter={{ kind: "all" }}
          page={f.page}
          apiQuery=""
          gradients={f.gradients}
          showToolsOn={f.hovered}
        />
      </div>
      <PreviewBar theme={look.theme} accent={look.accent} />
    </BrandScope>
  );
}
