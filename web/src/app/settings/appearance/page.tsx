// SPDX-License-Identifier: AGPL-3.0-only
import { apiGet } from "@/api/server";
import type { Branding } from "@/api/types";
import { Appearance } from "@/components/appearance/Appearance";
import { AppShell } from "@/components/AppShell";
import { getShell } from "@/lib/shell";
import type { Metadata } from "next";

export const metadata: Metadata = { title: "Appearance" };

export default async function AppearancePage() {
  const [branding, shell] = await Promise.all([apiGet<Branding>("/org/branding"), getShell()]);
  return (
    <AppShell
      t={shell.t}
      active="settings"
      unread={shell.unread}
      inbox={shell.inbox}
      storage={shell.storage}
      user={shell.user}
    >
      <Appearance branding={branding} />
    </AppShell>
  );
}
