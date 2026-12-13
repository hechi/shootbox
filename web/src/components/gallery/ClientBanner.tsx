// SPDX-License-Identifier: AGPL-3.0-only
import type { AssetCounts } from "@/api/types";
import type { Translate } from "@/i18n";
import { countFor, galleryHref, type GalleryQuery } from "@/lib/gallery";
import { initialOf } from "@/lib/clientGallery";
import Link from "next/link";
import styles from "./ClientBanner.module.css";

const when = new Intl.DateTimeFormat("en-US", {
  hour12: false,
  day: "numeric",
  month: "short",
  hour: "2-digit",
  minute: "2-digit",
});

/**
 * Above the grid while it shows what clients marked (screen 30): who it is about, how many files, and a chip for
 * each client to look at one at a time. `sentAt` is when they sent their selection, when the person came from the
 * inbox.
 */
export function ClientBanner({
  t,
  shootId,
  query,
  counts,
  sentAt,
}: {
  t: Translate;
  shootId: string;
  query: GalleryQuery;
  counts: AssetCounts | undefined;
  sentAt?: string;
}) {
  if (query.filter.kind !== "clients") return null;
  const selected = query.filter.client;
  const clients = counts?.clients ?? [];
  const who = selected ? clients.find((c) => c.id === selected) : undefined;
  const count = countFor(query.filter, counts);
  const date = sentAt && !Number.isNaN(Date.parse(sentAt)) ? when.format(new Date(sentAt)) : null;
  const title =
    who && date
      ? t("gallery.client.sent", { name: who.name })
      : who
        ? t("gallery.client.marked", { name: who.name })
        : t("gallery.client.markedAll");
  const detail = date
    ? t("gallery.client.detail", { count, date })
    : t("gallery.client.detailNoDate", { count });
  const chip = (on: boolean) => `${styles.chip} ${on ? styles.chipOn : ""}`;
  return (
    <section className={styles.banner} aria-label={title}>
      <span className={styles.avatar} aria-hidden="true">
        {who ? initialOf(who.name) : "★"}
      </span>
      <span className={styles.title}>{title}</span>
      <span className={styles.detail}>{detail}</span>
      <nav className={styles.chips} aria-label={t("gallery.client.who")}>
        <Link
          href={galleryHref(shootId, query, { filter: { kind: "clients" } })}
          className={chip(!selected)}
          aria-current={!selected ? "true" : undefined}
        >
          {t("gallery.client.everyone")}
        </Link>
        {clients.map((c) => (
          <Link
            key={c.id}
            href={galleryHref(shootId, query, { filter: { kind: "clients", client: c.id } })}
            className={chip(c.id === selected)}
            aria-current={c.id === selected ? "true" : undefined}
          >
            {c.name}
          </Link>
        ))}
        <Link
          href={galleryHref(shootId, query, { filter: { kind: "all" } })}
          className={styles.all}
        >
          {t("gallery.client.showAll")}
        </Link>
      </nav>
    </section>
  );
}
