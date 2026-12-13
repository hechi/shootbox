// SPDX-License-Identifier: AGPL-3.0-only
import { apiGet } from "@/api/server";
import type { ApiKey } from "@/api/types";
import { AppShell } from "@/components/AppShell";
import { Integrations } from "@/components/integrations/Integrations";
import { originOf } from "@/lib/integrations";
import { getShell } from "@/lib/shell";
import type { Metadata } from "next";
import { headers } from "next/headers";

export const metadata: Metadata = { title: "Integrations" };

export default async function IntegrationsPage() {
  const [keys, h, shell] = await Promise.all([
    apiGet<{ items: ApiKey[] }>("/api-keys"),
    headers(),
    getShell(),
  ]);
  return (
    <AppShell
      t={shell.t}
      active="settings"
      unread={shell.unread}
      inbox={shell.inbox}
      storage={shell.storage}
      user={shell.user}
    >
      <Integrations keys={keys.items} origin={originOf(h)} />
    </AppShell>
  );
}
