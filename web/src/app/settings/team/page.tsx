// SPDX-License-Identifier: AGPL-3.0-only
import { apiGet } from "@/api/server";
import type { TeamMember } from "@/api/types";
import { AppShell } from "@/components/AppShell";
import { Team } from "@/components/team/Team";
import { getShell } from "@/lib/shell";
import type { Metadata } from "next";

export const metadata: Metadata = { title: "Team" };

export default async function TeamPage() {
  const [list, shell] = await Promise.all([
    apiGet<{ items: TeamMember[] }>("/org/members"),
    getShell(),
  ]);
  return (
    <AppShell
      t={shell.t}
      active="team"
      unread={shell.unread}
      inbox={shell.inbox}
      storage={shell.storage}
      user={shell.user}
    >
      <Team initial={list.items} />
    </AppShell>
  );
}
