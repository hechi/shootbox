// SPDX-License-Identifier: AGPL-3.0-only
import { ApiError, apiGet } from "@/api/server";
import type { EventPage, Inbox, StorageUsage, User } from "@/api/types";
import { getT } from "@/i18n/server";

async function optional<T>(path: string): Promise<T | undefined> {
  try {
    return await apiGet<T>(path);
  } catch (e) {
    // The sidebar may do without a number. A missing session is not caught here: it sends the visitor to sign in.
    if (e instanceof ApiError) return undefined;
    throw e;
  }
}

/** What the frame of every screen needs: the texts, the unread count, what waits in the inbox and the storage meter. */
export async function getShell() {
  const [t, storage, activity, inbox, me] = await Promise.all([
    getT(),
    optional<StorageUsage>("/org/storage"),
    optional<EventPage>("/activity?limit=1"),
    optional<Inbox>("/inbox?limit=1"),
    optional<User>("/me"),
  ]);
  const user = me ? { name: me.displayName, role: me.role } : undefined;
  return { t, storage, user, unread: activity?.unread ?? 0, inbox: inbox?.counts.all ?? 0 };
}
