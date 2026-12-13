// SPDX-License-Identifier: AGPL-3.0-only
import { apiGet } from "@/api/server";
import type { ShootPage, User } from "@/api/types";
import { Archive } from "@/components/archive/Archive";
import { AppShell } from "@/components/AppShell";
import { getShell } from "@/lib/shell";
import type { Metadata } from "next";

export const metadata: Metadata = { title: "Archive" };

export default async function ArchivePage() {
  const [page, me, shell] = await Promise.all([
    apiGet<ShootPage>("/shoots?status=archived&limit=50"),
    apiGet<User>("/me"),
    getShell(),
  ]);
  return (
    <AppShell
      t={shell.t}
      active="archive"
      unread={shell.unread}
      inbox={shell.inbox}
      storage={shell.storage}
      user={shell.user}
    >
      <Archive page={page} role={me.role} />
    </AppShell>
  );
}
