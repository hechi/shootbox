// SPDX-License-Identifier: AGPL-3.0-only
import { InviteForm } from "@/components/invite/InviteForm";
import { notFound } from "next/navigation";

/** The invitation page with the data of the reference screen 19, to compare the layout with the picture. */
export default function DesignInvite() {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  return (
    <InviteForm
      token="design"
      info={{
        shootName: "Summer campaign",
        studioName: "Han Solo",
        invitedBy: "Han Solo",
        role: "client",
        email: "leia@alderaan.example",
        accountExists: false,
      }}
      signedInAs={null}
    />
  );
}
