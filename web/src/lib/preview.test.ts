// SPDX-License-Identifier: AGPL-3.0-only
import { describe, expect, it } from "vitest";
import { previewHref, previewOf } from "./preview";

describe("previewOf", () => {
  it("reads theme, accent and studio name from the address", () => {
    expect(previewOf({ theme: "maritime", accent: "#2255aa", studio: "Han Solo" })).toEqual({
      theme: "maritime",
      accent: "#2255aa",
      studioName: "Han Solo",
    });
  });

  it("falls back to dark, the theme's accent and no name for anything unknown or malformed", () => {
    expect(previewOf({ theme: "neon", accent: "red;}", studio: "  " })).toEqual({
      theme: "dark",
      accent: "#FFD84D",
      studioName: "",
    });
    expect(previewOf({ theme: "maritime" }).accent).toBe("#4DB8FF");
  });

  it("takes the first of repeated values and cuts the name at 80 characters", () => {
    const p = previewOf({ theme: ["light", "dark"], studio: "x".repeat(200) });
    expect(p.theme).toBe("light");
    expect(p.studioName).toHaveLength(80);
  });
});

describe("previewHref", () => {
  it("builds an address that previewOf reads back", () => {
    const p = { theme: "light-gray" as const, accent: "#112233", studioName: "A & B" };
    const url = new URL(previewHref(p), "http://x");
    expect(url.pathname).toBe("/settings/appearance/preview");
    expect(previewOf(Object.fromEntries(url.searchParams))).toEqual(p);
  });
});
