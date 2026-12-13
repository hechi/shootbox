// SPDX-License-Identifier: AGPL-3.0-only
import { apiGet } from "@/api/server";
import type { EventPage, ShootPage } from "@/api/types";
import { ActivityFeed } from "@/components/activity/ActivityFeed";
import { AppShell } from "@/components/AppShell";
import { feedQuery, parseFeedFilter } from "@/lib/feed";
import { getShell } from "@/lib/shell";
import type { Metadata } from "next";

export const metadata: Metadata = { title: "Activity" };

type Props = { searchParams: Promise<Record<string, string | string[] | undefined>> };

export default async function ActivityPage({ searchParams }: Props) {
  const filter = parseFeedFilter((await searchParams).actor);
  const q = feedQuery(filter);
  const [page, shoots, shell] = await Promise.all([
    apiGet<EventPage>(`/activity?limit=50${q ? `&${q}` : ""}`),
    apiGet<ShootPage>("/shoots?limit=200"),
    getShell(),
  ]);
  const modes = Object.fromEntries(shoots.items.map((s) => [s.id, s.mode]));
  return (
    <AppShell
      t={shell.t}
      active="activity"
      unread={shell.unread}
      inbox={shell.inbox}
      storage={shell.storage}
      user={shell.user}
    >
      <ActivityFeed page={page} filter={filter} modes={modes} />
    </AppShell>
  );
}
