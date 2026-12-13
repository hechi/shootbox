// SPDX-License-Identifier: AGPL-3.0-only
import { ApiError, apiGet } from "@/api/server";
import type { Collection } from "@/api/types";
import { AppShell } from "@/components/AppShell";
import { Collections } from "@/components/collections/Collections";
import { getShell } from "@/lib/shell";
import type { Metadata } from "next";

export const metadata: Metadata = { title: "Collections" };

export default async function CollectionsPage() {
  const shell = await getShell();
  let items: Collection[] = [];
  let unavailable = false;
  try {
    items = (await apiGet<{ items: Collection[] }>("/collections")).items;
  } catch (e) {
    if (e instanceof ApiError && e.status === 403) unavailable = true;
    else throw e;
  }
  return (
    <AppShell
      t={shell.t}
      active="collections"
      unread={shell.unread}
      inbox={shell.inbox}
      storage={shell.storage}
      user={shell.user}
    >
      <Collections items={items} unavailable={unavailable} />
    </AppShell>
  );
}
