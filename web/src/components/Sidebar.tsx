// SPDX-License-Identifier: AGPL-3.0-only
import type { MessageKey, Translate } from "@/i18n";
import { formatBytes } from "@/lib/format";
import Link from "next/link";
import styles from "./Sidebar.module.css";

export type NavKey =
  "shoots" | "inbox" | "collections" | "activity" | "archive" | "team" | "settings";

/** Where each entry leads. An entry without an address is not built yet. */
const items: { key: NavKey; label: MessageKey; href?: string }[] = [
  { key: "shoots", label: "nav.shoots", href: "/" },
  { key: "inbox", label: "nav.inbox", href: "/inbox" },
  { key: "collections", label: "nav.collections", href: "/collections" },
  { key: "activity", label: "nav.activity", href: "/activity" },
  { key: "archive", label: "nav.archive", href: "/archive" },
  { key: "team", label: "nav.team", href: "/settings/team" },
  { key: "settings", label: "nav.settings", href: "/settings/integrations" },
];

export type StorageMeter = { usedBytes: number; quotaBytes?: number | null };

export function Sidebar({
  t,
  active,
  unread = 0,
  inbox = 0,
  storage,
}: {
  t: Translate;
  active: NavKey;
  unread?: number;
  /** Comments and selections waiting for an answer. */
  inbox?: number;
  storage?: StorageMeter;
}) {
  return (
    <aside className={styles.sidebar}>
      <Link href="/" className={styles.brand}>
        <span className={styles.mark} aria-hidden="true">
          <span className={styles.dot} />
        </span>
        <span className={styles.word}>{t("app.name")}</span>
      </Link>
      <nav aria-label={t("app.name")}>
        <ul className={styles.nav}>
          {items.map((item) => {
            const current = item.key === active;
            const count = item.key === "activity" ? unread : item.key === "inbox" ? inbox : 0;
            const badge =
              count > 0 ? (
                <span
                  className={styles.badge}
                  aria-label={t(item.key === "inbox" ? "nav.open" : "nav.unread", { count })}
                >
                  {count}
                </span>
              ) : null;
            return (
              <li key={item.key}>
                {item.href ? (
                  <Link
                    href={item.href}
                    className={`${styles.item} ${current ? styles.active : ""}`}
                    aria-current={current ? "page" : undefined}
                  >
                    {t(item.label)}
                    {badge}
                  </Link>
                ) : (
                  <span
                    className={`${styles.item} ${styles.unavailable}`}
                    title={t("nav.unavailable")}
                  >
                    {t(item.label)}
                    {badge}
                  </span>
                )}
              </li>
            );
          })}
        </ul>
      </nav>
      {storage ? <Storage t={t} storage={storage} /> : null}
    </aside>
  );
}

function Storage({ t, storage }: { t: Translate; storage: StorageMeter }) {
  const used = formatBytes(storage.usedBytes);
  const quota = storage.quotaBytes;
  const share = quota ? Math.min(1, Math.max(0, storage.usedBytes / quota)) : undefined;
  return (
    <div className={styles.storage}>
      <div className={styles.storageLabel}>{t("storage.label")}</div>
      {quota && share !== undefined ? (
        <div
          className={styles.meter}
          role="meter"
          aria-label={t("storage.usedOf", { used, quota: formatBytes(quota) })}
          aria-valuemin={0}
          aria-valuemax={100}
          aria-valuenow={Math.round(share * 100)}
        >
          <div className={styles.meterFill} style={{ width: `${share * 100}%` }} />
        </div>
      ) : null}
      <div className={styles.storageUsed}>{t("storage.used", { size: used })}</div>
    </div>
  );
}
