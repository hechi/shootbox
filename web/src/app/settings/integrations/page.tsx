// SPDX-License-Identifier: AGPL-3.0-only
import { apiGet } from "@/api/server";
import type { ApiKey } from "@/api/types";
import { Integrations } from "@/components/integrations/Integrations";
import { originOf } from "@/lib/integrations";
import type { Metadata } from "next";
import { headers } from "next/headers";

export const metadata: Metadata = { title: "Integrations" };

export default async function IntegrationsPage() {
  const [keys, h] = await Promise.all([apiGet<{ items: ApiKey[] }>("/api-keys"), headers()]);
  return <Integrations keys={keys.items} origin={originOf(h)} />;
}
