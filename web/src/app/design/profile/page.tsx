// SPDX-License-Identifier: AGPL-3.0-only
import { AppShell } from "@/components/AppShell";
import { Profile } from "@/components/profile/Profile";
import { getT } from "@/i18n/server";
import { notFound } from "next/navigation";

/** The profile with the data of the reference screen 27, to compare the layout with the picture. */
export default async function DesignProfile() {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  const t = await getT();
  return (
    <AppShell
      t={t}
      active="profile"
      unread={7}
      inbox={5}
      storage={{ usedBytes: 246_000_000_000, quotaBytes: 500_000_000_000 }}
      user={{ name: "Han Solo", role: "owner" }}
    >
      <Profile
        user={{ displayName: "Han Solo", email: "han@rebels.example", role: "owner" }}
        appearance={{ theme: "dark" }}
      />
    </AppShell>
  );
}
