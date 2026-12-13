// SPDX-License-Identifier: AGPL-3.0-only
import { AppShell } from "@/components/AppShell";
import { Inbox } from "@/components/inbox/Inbox";
import { getT } from "@/i18n/server";
import { inboxFixture as f } from "@/lib/designFixtures";
import { notFound } from "next/navigation";

/** The inbox with the data of the reference screen 21, to compare the layout with the picture. */
export default async function DesignInbox() {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  const t = await getT();
  return (
    <AppShell t={t} active="inbox" unread={7} inbox={5}>
      <Inbox inbox={f.inbox} filter="all" now={f.now} />
    </AppShell>
  );
}
