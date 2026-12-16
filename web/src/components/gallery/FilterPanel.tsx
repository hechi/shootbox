// SPDX-License-Identifier: AGPL-3.0-only
import type { ActivityEvent, AssetCounts } from "@/api/types";
import type { MessageKey, Translate } from "@/i18n";
import { activitySentence } from "@/lib/activity";
import {
  countFor,
  flags,
  galleryHref,
  labels,
  sameFilter,
  sorts,
  toggleLabel,
  type GalleryFilter,
  type GalleryQuery,
} from "@/lib/gallery";
import Link from "next/link";
import type { ReactNode } from "react";
import styles from "./FilterPanel.module.css";
import { ViewToggles } from "./GalleryView";

const flagKeys = {
  yes: "gallery.filter.flagYes",
  maybe: "gallery.filter.flagMaybe",
  no: "gallery.filter.flagNo",
} as const;

const rows: { filter: GalleryFilter; label: MessageKey }[] = [
  { filter: { kind: "all" }, label: "gallery.filter.all" },
  { filter: { kind: "clients" }, label: "gallery.filter.clients" },
  { filter: { kind: "stars" }, label: "gallery.filter.stars" },
  { filter: { kind: "labels" }, label: "gallery.filter.labels" },
  ...flags.map((flag) => ({
    filter: { kind: "flag", flag } as GalleryFilter,
    label: flagKeys[flag] as MessageKey,
  })),
  { filter: { kind: "liked" }, label: "gallery.filter.liked" },
  { filter: { kind: "comments" }, label: "gallery.filter.comments" },
  { filter: { kind: "video" }, label: "gallery.filter.video" },
];

/** The left column of a gallery: filters with their numbers, the order, what to show, and the latest news. */
export function FilterPanel({
  t,
  shootId,
  query,
  counts,
  activity,
  archive,
  look,
}: {
  t: Translate;
  shootId: string;
  query: GalleryQuery;
  counts: AssetCounts | undefined;
  activity: ActivityEvent[];
  /** The button that archives the shoot, for those who may. */
  archive?: ReactNode;
  /** The row that opens the look of this gallery, for those who may change it. */
  look?: ReactNode;
}) {
  return (
    <aside className={styles.panel}>
      <h2 className={styles.heading}>{t("gallery.filter")}</h2>
      <ul className={styles.filters}>
        {rows.map((row) => {
          const clientRow = row.filter.kind === "clients";
          // one client's files are still "marked by clients"
          const active = clientRow
            ? query.filter.kind === "clients"
            : sameFilter(row.filter, query.filter);
          const count = countFor(row.filter, counts);
          if (clientRow && count === 0 && !active) return null;
          return (
            <li key={row.label} className={styles.filterRow}>
              <Link
                href={galleryHref(shootId, query, { filter: row.filter })}
                className={`${styles.filter} ${active ? styles.active : ""}`}
                aria-current={active ? "true" : undefined}
                aria-label={`${t(row.label)} ${count}`}
              >
                <span>{t(row.label)}</span>
                <span className={styles.count}>{count}</span>
              </Link>
              {row.filter.kind === "labels" ? (
                <LabelDots t={t} shootId={shootId} query={query} counts={counts} />
              ) : null}
            </li>
          );
        })}
      </ul>
      {query.filter.kind === "label" ? (
        <p className={styles.labelHint}>
          {t("gallery.filter.labelsOn", {
            names: query.filter.labels
              .map((l) => upperFirst(t(`label.${l}`)))
              .join(` ${t("gallery.filter.or")} `),
          })}
        </p>
      ) : null}

      <h2 className={styles.heading}>{t("gallery.arrange")}</h2>
      <div className={styles.sorts}>
        {sorts.map((sort) => (
          <Link
            key={sort}
            href={galleryHref(shootId, query, { sort })}
            className={`${styles.sort} ${sort === query.sort ? styles.sortActive : ""}`}
            aria-current={sort === query.sort ? "true" : undefined}
          >
            {t(`gallery.sort.${sort}`)}
          </Link>
        ))}
      </div>

      <h2 className={styles.heading}>{t("gallery.view")}</h2>
      <ViewToggles />

      {look || archive ? (
        <div className={styles.bottom}>
          {look ? (
            <section className={styles.look} aria-label={t("gallery.look.heading")}>
              <h2 className={styles.heading}>{t("gallery.look.heading")}</h2>
              {look}
            </section>
          ) : null}
          {archive ? <div className={styles.archive}>{archive}</div> : null}
        </div>
      ) : null}

      <section className={styles.live} aria-label={t("gallery.live")}>
        <h2 className={styles.liveTitle}>{t("gallery.live")}</h2>
        <p className={styles.liveText}>
          {activity.length > 0
            ? activity.map((e) => (
                <span key={e.id} className={styles.liveLine}>
                  {activitySentence(t, e)}
                </span>
              ))
            : t("gallery.live.none")}
        </p>
      </section>
    </aside>
  );
}

const upperFirst = (text: string) => text.charAt(0).toLocaleUpperCase() + text.slice(1);

/**
 * One dot per color label. A dot switches its color on or off in the filter, and the files that have any of the
 * colors on show. The name is there for those who cannot tell the colors apart.
 */
function LabelDots({
  t,
  shootId,
  query,
  counts,
}: {
  t: Translate;
  shootId: string;
  query: GalleryQuery;
  counts: AssetCounts | undefined;
}) {
  const picked = query.filter.kind === "label" ? query.filter.labels : [];
  return (
    <span className={styles.dots}>
      {labels.map((label) => {
        const name = t(`label.${label}`);
        const active = picked.includes(label);
        return (
          <Link
            key={label}
            href={galleryHref(shootId, query, { filter: toggleLabel(query.filter, label) })}
            className={`${styles.labelDot} ${active ? styles.labelActive : ""} ${
              picked.length > 0 && !active ? styles.labelDim : ""
            }`}
            style={{ background: `var(--label-${label})` }}
            aria-label={`${t("gallery.filter.label", { label: name })} (${counts?.labels?.[label] ?? 0})`}
            aria-current={active ? "true" : undefined}
            title={name}
          />
        );
      })}
    </span>
  );
}
