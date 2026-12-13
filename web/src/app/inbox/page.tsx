// SPDX-License-Identifier: AGPL-3.0-only
import { apiGet } from "@/api/server";
import type { Inbox as InboxData } from "@/api/types";
import { AppShell } from "@/components/AppShell";
import { Inbox } from "@/components/inbox/Inbox";
import { inboxQuery, parseInboxFilter } from "@/lib/inbox";
import { getShell } from "@/lib/shell";
import type { Metadata } from "next";

export const metadata: Metadata = { title: "Inbox" };

type Props = { searchParams: Promise<Record<string, string | string[] | undefined>> };

export default async function InboxPage({ searchParams }: Props) {
  const filter = parseInboxFilter((await searchParams).kind);
  const [inbox, shell] = await Promise.all([
    apiGet<InboxData>(`/inbox?limit=100${inboxQuery(filter)}`),
    getShell(),
  ]);
  return (
    <AppShell
      t={shell.t}
      active="inbox"
      unread={shell.unread}
      inbox={inbox.counts.all}
      storage={shell.storage}
      user={shell.user}
    >
      <Inbox inbox={inbox} filter={filter} />
    </AppShell>
  );
}
