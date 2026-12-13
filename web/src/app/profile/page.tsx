// SPDX-License-Identifier: AGPL-3.0-only
import { apiGet } from "@/api/server";
import type { User, UserAppearance } from "@/api/types";
import { AppShell } from "@/components/AppShell";
import { Profile } from "@/components/profile/Profile";
import { getShell } from "@/lib/shell";
import type { Metadata } from "next";

export const metadata: Metadata = { title: "Profile" };

/** The signed-in person: who they are, and how ShootBox looks for them. */
export default async function ProfilePage() {
  const [me, appearance, shell] = await Promise.all([
    apiGet<User>("/me"),
    apiGet<UserAppearance>("/me/appearance"),
    getShell(),
  ]);
  return (
    <AppShell
      t={shell.t}
      active="profile"
      unread={shell.unread}
      inbox={shell.inbox}
      storage={shell.storage}
      user={shell.user}
    >
      <Profile user={me} appearance={appearance} />
    </AppShell>
  );
}
