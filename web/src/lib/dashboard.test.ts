// SPDX-License-Identifier: AGPL-3.0-only
import { describe, expect, it } from "vitest";
import { apiQuery, nextLimit, pageHref, parseQuery } from "./dashboard";

describe("parseQuery", () => {
  it("uses defaults", () => {
    expect(parseQuery({})).toEqual({ filter: "all", q: "", limit: 48 });
  });
  it("ignores unknown filters and bad limits, and caps the limit", () => {
    expect(parseQuery({ filter: "x", limit: "abc" })).toEqual({ filter: "all", q: "", limit: 48 });
    expect(parseQuery({ limit: "9999" }).limit).toBe(200);
    expect(parseQuery({ limit: "0" }).limit).toBe(1);
  });
  it("trims the search and takes the first of repeated values", () => {
    expect(parseQuery({ q: ["  sky ", "b"], filter: ["needs-review"] })).toMatchObject({
      q: "sky",
      filter: "needs-review",
    });
  });
});

describe("apiQuery", () => {
  it("maps the filters to the API", () => {
    expect(apiQuery({ filter: "collaborating", q: "", limit: 48 })).toBe(
      "limit=48&mode=collaboration",
    );
    expect(apiQuery({ filter: "presenting", q: "a b", limit: 10 })).toBe(
      "limit=10&q=a+b&mode=presentation",
    );
    expect(apiQuery({ filter: "needs-review", q: "", limit: 48 })).toBe(
      "limit=48&needsReview=true",
    );
  });
});

describe("pageHref", () => {
  it("leaves out defaults", () => {
    const q = { filter: "all" as const, q: "", limit: 48 };
    expect(pageHref(q)).toBe("/");
    expect(pageHref(q, { filter: "presenting" })).toBe("/?filter=presenting");
    expect(pageHref({ ...q, q: "x" }, { limit: 96 })).toBe("/?q=x&limit=96");
  });
  it("goes back to the first page size when the limit is cleared", () => {
    const q = { filter: "all" as const, q: "x", limit: 96 };
    expect(pageHref(q, { filter: "presenting", limit: undefined })).toBe("/?filter=presenting&q=x");
    expect(pageHref(q, { filter: "presenting" })).toBe("/?filter=presenting&q=x&limit=96");
  });
});

describe("nextLimit", () => {
  it("doubles up to the largest page", () => {
    expect(nextLimit(48)).toBe(96);
    expect(nextLimit(150)).toBe(200);
    expect(nextLimit(200)).toBeNull();
  });
});
