// SPDX-License-Identifier: AGPL-3.0-only
import { apiGet } from "@/api/server";
import type { ShootPage } from "@/api/types";
import { AppShell } from "@/components/AppShell";
import { Dashboard } from "@/components/Dashboard";
import { apiQuery, parseQuery } from "@/lib/dashboard";
import { getShell } from "@/lib/shell";
import type { CardShoot } from "@/lib/shootCard";

type SearchParams = Promise<Record<string, string | string[] | undefined>>;

export default async function ShootsPage({ searchParams }: { searchParams: SearchParams }) {
  const query = parseQuery(await searchParams);
  const [page, shell] = await Promise.all([
    apiGet<ShootPage>(`/shoots?${apiQuery(query)}`),
    getShell(),
  ]);
  const counts = page.counts ?? { all: 0, collaboration: 0, presentation: 0, needsReview: 0 };
  const shoots: CardShoot[] = page.items.map((s) => ({
    id: s.id,
    name: s.name,
    clientName: s.clientName,
    mode: s.mode,
    status: s.status,
    assetCount: s.assetCount,
    stats: s.stats ? { ...s.stats } : undefined,
    coverAssetId: s.coverAssetId,
    live: s.stats?.live ?? false,
  }));
  return (
    <AppShell
      t={shell.t}
      active="shoots"
      unread={shell.unread}
      inbox={shell.inbox}
      storage={shell.storage}
      user={shell.user}
    >
      <Dashboard
        t={shell.t}
        shoots={shoots}
        counts={counts}
        query={query}
        hasMore={Boolean(page.nextCursor)}
      />
    </AppShell>
  );
}
