// SPDX-License-Identifier: AGPL-3.0-only
import type { Translate } from "@/i18n";
import type { ReactNode } from "react";
import styles from "./AppShell.module.css";
import { Sidebar, type NavKey, type SidebarUser, type StorageMeter } from "./Sidebar";

/** The frame of every screen of the signed-in app: the sidebar and the page. */
export function AppShell({
  t,
  active,
  unread,
  inbox,
  storage,
  user,
  children,
}: {
  t: Translate;
  active: NavKey;
  unread?: number;
  inbox?: number;
  storage?: StorageMeter;
  user?: SidebarUser;
  children: ReactNode;
}) {
  return (
    <div className={styles.shell}>
      <Sidebar t={t} active={active} unread={unread} inbox={inbox} storage={storage} user={user} />
      <main className={styles.main}>{children}</main>
    </div>
  );
}
