// SPDX-License-Identifier: AGPL-3.0-only
import type { Translate } from "@/i18n";
import { filters, nextLimit, pageHref, type DashboardQuery, type Filter } from "@/lib/dashboard";
import type { CardShoot } from "@/lib/shootCard";
import Link from "next/link";
import styles from "./Dashboard.module.css";
import { ShootCard } from "./ShootCard";

export type FilterCounts = {
  all: number;
  collaboration: number;
  presentation: number;
  needsReview: number;
};

const labels = {
  all: "filter.all",
  collaborating: "filter.collaborating",
  presenting: "filter.presenting",
  "needs-review": "filter.needsReview",
} as const;

function countOf(filter: Filter, counts: FilterCounts): number {
  switch (filter) {
    case "all":
      return counts.all;
    case "collaborating":
      return counts.collaboration;
    case "presenting":
      return counts.presentation;
    case "needs-review":
      return counts.needsReview;
  }
}

/** The list of shoots: search, filters and the cards. */
export function Dashboard({
  t,
  shoots,
  counts,
  query,
  hasMore,
  gradients,
}: {
  t: Translate;
  shoots: CardShoot[];
  counts: FilterCounts;
  query: DashboardQuery;
  hasMore: boolean;
  /** Fixed covers for design checks, by shoot id. */
  gradients?: Record<string, [string, string]>;
}) {
  const more = nextLimit(query.limit);
  return (
    <>
      <header className={styles.header}>
        <h1 className={styles.title}>{t("dashboard.title")}</h1>
        <form className={styles.search} role="search" action="/" method="get">
          {query.filter !== "all" ? (
            <input type="hidden" name="filter" value={query.filter} />
          ) : null}
          <input
            className={styles.searchInput}
            type="search"
            name="q"
            defaultValue={query.q}
            placeholder={t("dashboard.search")}
            aria-label={t("dashboard.search")}
            maxLength={200}
          />
        </form>
        <Link href="/shoots/new" className={styles.newShoot}>
          {t("dashboard.new")}
        </Link>
      </header>

      <nav className={styles.pills} aria-label={t("filter.label")}>
        {filters.map((filter) => (
          <Link
            key={filter}
            href={pageHref(query, { filter, limit: undefined })}
            className={`${styles.pill} ${filter === query.filter ? styles.pillActive : ""}`}
            aria-current={filter === query.filter ? "true" : undefined}
          >
            {t(labels[filter], { count: countOf(filter, counts) })}
          </Link>
        ))}
      </nav>

      {shoots.length > 0 ? (
        <ul className={styles.grid}>
          {shoots.map((shoot) => (
            <li key={shoot.id}>
              <ShootCard t={t} shoot={shoot} gradient={gradients?.[shoot.id]} />
            </li>
          ))}
        </ul>
      ) : (
        <Empty t={t} filtered={counts.all > 0 || query.q !== "" || query.filter !== "all"} />
      )}

      {hasMore && more ? (
        <p className={styles.more}>
          <Link href={pageHref(query, { limit: more })} className={styles.moreLink}>
            {t("dashboard.more")}
          </Link>
        </p>
      ) : null}
    </>
  );
}

function Empty({ t, filtered }: { t: Translate; filtered: boolean }) {
  if (filtered) return <p className={styles.empty}>{t("dashboard.none")}</p>;
  return (
    <section className={styles.emptyState}>
      <h2 className={styles.emptyTitle}>{t("dashboard.empty.title")}</h2>
      <p className={styles.empty}>{t("dashboard.empty.text")}</p>
    </section>
  );
}
