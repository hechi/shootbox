// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { Inbox as InboxData } from "@/api/types";
import { useT } from "@/i18n/provider";
import {
  inboxFilters,
  inboxHref,
  inboxTitle,
  personColor,
  replyHref,
  selectionHref,
  withoutItem,
  type InboxFilter,
} from "@/lib/inbox";
import { feedTime } from "@/lib/feed";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState } from "react";
import styles from "./Inbox.module.css";

const filterKeys = {
  all: "inbox.all",
  comment: "inbox.comments",
  selection: "inbox.selections",
} as const;

const countOf = (inbox: InboxData, f: InboxFilter) =>
  f === "all"
    ? inbox.counts.all
    : f === "comment"
      ? inbox.counts.comments
      : inbox.counts.selections;

/** Screen 21: what needs an answer, newest first. A comment leaves when it is resolved. */
export function Inbox({
  inbox: initial,
  filter,
  now,
}: {
  inbox: InboxData;
  filter: InboxFilter;
  /** A fixed time for design checks. */
  now?: string;
}) {
  const t = useT();
  const router = useRouter();
  const [inbox, setInbox] = useState(initial);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState<string | null>(null);

  useEffect(() => {
    // eslint-disable-next-line react-hooks/set-state-in-effect -- follows the page the server sent
    setInbox(initial);
  }, [initial]);

  const at = now ? new Date(now) : undefined;

  const send = async (id: string, request: () => Promise<Response>) => {
    if (busy) return false;
    setBusy(id);
    setError(null);
    const res = await request().catch(() => null);
    setBusy(null);
    if (!res?.ok) {
      setError(t("inbox.failed"));
      return false;
    }
    setInbox((current) => withoutItem(current, id));
    // the sidebar shows the number
    router.refresh();
    return true;
  };

  const resolve = (id: string) =>
    send(id, () =>
      fetch(`/v1/comments/${id}`, {
        method: "PATCH",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ resolved: true }),
      }),
    );

  const open = async (id: string, href: string) => {
    if (await send(id, () => fetch(`/v1/inbox/${id}/done`, { method: "POST" }))) router.push(href);
  };

  return (
    <>
      <h1 className={styles.title}>{t("inbox.title")}</h1>
      <p className={styles.subtitle}>{t("inbox.subtitle")}</p>
      <nav className={styles.pills} aria-label={t("inbox.filter")}>
        {inboxFilters.map((f) => (
          <Link
            key={f}
            href={inboxHref(f)}
            className={`${styles.pill} ${f === filter ? styles.pillOn : ""}`}
            aria-current={f === filter ? "true" : undefined}
          >
            {t(filterKeys[f])} <span className={styles.count}>{countOf(inbox, f)}</span>
          </Link>
        ))}
      </nav>
      {error ? (
        <p className={styles.problem} role="alert">
          {error}
        </p>
      ) : null}

      {inbox.items.length === 0 ? (
        <p className={styles.empty}>{t("inbox.empty")}</p>
      ) : (
        <ol className={styles.list}>
          {inbox.items.map((item) => {
            const reply = replyHref(item);
            return (
              <li key={item.id} className={styles.entry}>
                <span
                  className={styles.dot}
                  style={{ background: personColor(item.actor) }}
                  aria-hidden="true"
                />
                <span className={styles.text}>
                  <span className={styles.what}>{inboxTitle(t, item)}</span>
                  <span className={styles.context}>
                    {t("feed.context", { when: feedTime(t, item.at, at), where: item.shootName })}
                  </span>
                </span>
                <span className={styles.actions}>
                  {item.kind === "comment" ? (
                    <>
                      <Link href={reply} className={styles.primary}>
                        {t("inbox.reply")}
                      </Link>
                      <button
                        type="button"
                        className={styles.secondary}
                        disabled={busy === item.id}
                        onClick={() => resolve(item.id)}
                        aria-label={`${t("inbox.resolve")}: ${item.assetName ?? ""}`}
                      >
                        {t("inbox.resolve")}
                      </button>
                    </>
                  ) : (
                    <button
                      type="button"
                      className={`${styles.primary} ${styles.wide}`}
                      disabled={busy === item.id}
                      onClick={() => open(item.id, selectionHref(item))}
                    >
                      {t("inbox.openSelection")}
                    </button>
                  )}
                </span>
              </li>
            );
          })}
        </ol>
      )}
      <p className={styles.note}>{t("inbox.note")}</p>
    </>
  );
}
