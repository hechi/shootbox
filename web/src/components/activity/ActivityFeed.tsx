// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { ActivityEvent, EventPage } from "@/api/types";
import { useT } from "@/i18n/provider";
import {
  feedColor,
  feedContext,
  feedFilters,
  feedHref,
  feedTitle,
  type FeedFilter,
} from "@/lib/feed";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";
import styles from "./ActivityFeed.module.css";

const filterKeys = {
  everyone: "feed.everyone",
  me: "feed.me",
  team: "feed.team",
  clients: "feed.clients",
} as const;

/** Screen 11: what happened in all shoots, newest first, with what is not read yet. */
export function ActivityFeed({
  page,
  filter,
  modes,
  now,
}: {
  page: EventPage;
  filter: FeedFilter;
  /** How each shoot is shared, by shoot id, for the second line. */
  modes: Record<string, "collaboration" | "presentation">;
  /** A fixed time for design checks. */
  now?: string;
}) {
  const t = useT();
  const router = useRouter();
  const [items, setItems] = useState<ActivityEvent[]>(page.items);
  const [cursor, setCursor] = useState(page.nextCursor ?? null);
  const [unread, setUnread] = useState(page.unread ?? 0);

  useEffect(() => {
    /* eslint-disable react-hooks/set-state-in-effect -- follows the page the server sent */
    setItems(page.items);
    setCursor(page.nextCursor ?? null);
    setUnread(page.unread ?? 0);
    /* eslint-enable react-hooks/set-state-in-effect */
  }, [page]);

  const at = now ? new Date(now) : undefined;

  const markRead = async () => {
    const res = await fetch("/v1/activity/read", { method: "POST" }).catch(() => null);
    if (!res?.ok) return;
    setItems((list) => list.map((e) => ({ ...e, read: true })));
    setUnread(0);
    router.refresh();
  };

  const more = async () => {
    if (!cursor) return;
    const q = new URLSearchParams({ cursor });
    if (filter !== "everyone") q.set("actor", filter);
    const res = await fetch(`/v1/activity?${q}`).catch(() => null);
    if (!res?.ok) return;
    const next = (await res.json()) as EventPage;
    setItems((list) => [...list, ...next.items.filter((n) => !list.some((x) => x.id === n.id))]);
    setCursor(next.nextCursor ?? null);
  };

  return (
    <>
      <h1 className={styles.title}>{t("feed.title")}</h1>
      <div className={styles.bar}>
        <nav className={styles.pills} aria-label={t("feed.filter")}>
          {feedFilters.map((f) => (
            <Link
              key={f}
              href={f === "everyone" ? "/activity" : `/activity?actor=${f}`}
              className={`${styles.pill} ${f === filter ? styles.pillOn : ""}`}
              aria-current={f === filter ? "true" : undefined}
            >
              {t(filterKeys[f])}
            </Link>
          ))}
        </nav>
        <button
          type="button"
          className={styles.markRead}
          onClick={markRead}
          disabled={unread === 0}
        >
          {t("feed.markRead")}
        </button>
      </div>

      {items.length === 0 ? (
        <p className={styles.empty}>{t("feed.empty")}</p>
      ) : (
        <ol className={styles.list}>
          {items.map((e) => {
            const href = feedHref(e);
            const body = (
              <>
                <span
                  className={styles.dot}
                  style={{ background: feedColor(e.type) }}
                  aria-hidden="true"
                />
                <span className={styles.text}>
                  <span className={styles.what}>{feedTitle(t, e).text}</span>
                  <span className={styles.context}>{feedContext(t, e, modes, at)}</span>
                </span>
                {e.read === false ? (
                  <span className={styles.unread} role="img" aria-label={t("feed.unread")} />
                ) : null}
              </>
            );
            return (
              <li key={e.id}>
                {href ? (
                  <Link href={href} className={styles.entry}>
                    {body}
                  </Link>
                ) : (
                  <div className={styles.entry}>{body}</div>
                )}
              </li>
            );
          })}
        </ol>
      )}
      {cursor ? (
        <p className={styles.moreRow}>
          <button type="button" className={styles.more} onClick={more}>
            {t("feed.more")}
          </button>
        </p>
      ) : null}
    </>
  );
}
