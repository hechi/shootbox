// SPDX-License-Identifier: AGPL-3.0-only

export type Filter = "all" | "collaborating" | "presenting" | "needs-review";

export const filters: Filter[] = ["all", "collaborating", "presenting", "needs-review"];

const pageSize = 48;
const maxPageSize = 200;

export type DashboardQuery = { filter: Filter; q: string; limit: number };

type Params = Record<string, string | string[] | undefined>;

function first(value: string | string[] | undefined): string | undefined {
  return Array.isArray(value) ? value[0] : value;
}

/** Reads the address of the page. Anything unknown is ignored, so a mistyped address still shows the list. */
export function parseQuery(params: Params): DashboardQuery {
  const filter = filters.find((f) => f === first(params.filter)) ?? "all";
  const q = (first(params.q) ?? "").trim().slice(0, 200);
  const asked = Number.parseInt(first(params.limit) ?? "", 10);
  const limit = Number.isFinite(asked) ? Math.min(Math.max(asked, 1), maxPageSize) : pageSize;
  return { filter, q, limit };
}

/** The query for the server's `GET /shoots`. */
export function apiQuery({ filter, q, limit }: DashboardQuery): string {
  const params = new URLSearchParams({ limit: String(limit) });
  if (q) params.set("q", q);
  if (filter === "collaborating") params.set("mode", "collaboration");
  if (filter === "presenting") params.set("mode", "presentation");
  if (filter === "needs-review") params.set("needsReview", "true");
  return params.toString();
}

/** An address of the page with some of its settings changed. Settings at their default are left out. */
export function pageHref(query: DashboardQuery, change: Partial<DashboardQuery> = {}): string {
  // a change that is undefined means: back to the default
  const next = {
    filter: change.filter ?? query.filter,
    q: change.q ?? query.q,
    limit: "limit" in change ? (change.limit ?? pageSize) : query.limit,
  };
  const params = new URLSearchParams();
  if (next.filter !== "all") params.set("filter", next.filter);
  if (next.q) params.set("q", next.q);
  if (next.limit !== pageSize) params.set("limit", String(next.limit));
  const text = params.toString();
  return text ? `/?${text}` : "/";
}

/** The size of the next, larger page. Null when the largest page is already shown. */
export function nextLimit(limit: number): number | null {
  return limit >= maxPageSize ? null : Math.min(limit * 2, maxPageSize);
}
