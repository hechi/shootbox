// SPDX-License-Identifier: AGPL-3.0-only
import type { ShareLink } from "@/api/types";
import { describe, expect, it } from "vitest";
import { shareFixture } from "./designFixtures";
import { createT } from "@/i18n";
import {
  dateValue,
  linkSummary,
  splitLinks,
  expiryOf,
  publicUrl,
  toolChange,
  toolOn,
  toolRows,
} from "./share";

const link = (extra: Partial<ShareLink> = {}): ShareLink => ({ ...shareFixture.link, ...extra });
const row = (key: string) => toolRows.find((r) => r.key === key)!;

describe("tools", () => {
  it("are on when the link and the shoot allow them", () => {
    expect(toolOn(row("comments"), link(), {})).toBe(true);
    expect(toolOn(row("downloads"), link(), {})).toBe(false);
    expect(toolOn(row("comments"), link(), { comments: false })).toBe(false);
    expect(
      toolOn(row("starsHearts"), link({ permissions: { stars: true, likes: false } }), {}),
    ).toBe(false);
  });
  it("switch the link, and the shoot too when the shoot has the tool off", () => {
    expect(toolChange(row("starsHearts"), false, {})).toEqual({
      link: { stars: false, likes: false },
      shoot: null,
    });
    expect(toolChange(row("downloads"), true, { downloads: false })).toEqual({
      link: { downloads: true },
      shoot: { downloads: true },
    });
    expect(toolChange(row("comments"), true, {})).toEqual({
      link: { comments: true },
      shoot: null,
    });
  });
});

describe("links", () => {
  it("puts the address on this site", () => {
    expect(
      publicUrl({ url: "http://127.0.0.1:18091/s/abc_DEF-123" }, "https://pics.example.com"),
    ).toBe("https://pics.example.com/s/abc_DEF-123");
    expect(publicUrl({ url: "https://x/other" }, "https://pics.example.com")).toBe(
      "https://x/other",
    );
  });
  it("turns days into the end of the day and back", () => {
    expect(expiryOf("2027-01-30")).toBe("2027-01-30T23:59:59Z");
    expect(expiryOf("")).toBeNull();
    expect(expiryOf("30 Jan")).toBeNull();
    expect(dateValue("2027-01-30T23:59:59Z")).toBe("2027-01-30");
    expect(dateValue(null)).toBe("");
  });
});

describe("the list of links (screen 42)", () => {
  const t = createT("en");
  it("puts the links in use first, newest first, and the ended ones apart", () => {
    const { active, ended } = splitLinks(shareFixture.links, new Date("2026-12-15T00:00:00Z"));
    expect(active.map((l) => l.label)).toEqual(["Client review", "Leia & family"]);
    expect(ended.map((l) => l.label)).toEqual(["Agency", "First look"]);
    // a link past its day has ended too
    expect(splitLinks(shareFixture.links, new Date("2027-02-01T00:00:00Z")).ended).toHaveLength(3);
  });
  it("sums a link up in one line; a presentation names only downloads", () => {
    expect(linkSummary(t, link(), {})).toBe(
      "Ends 30 Jan 2027  ·  Labels, stars, comments, scribbles  ·  3 people opened it",
    );
    expect(linkSummary(t, shareFixture.links[1]!, {})).toBe(
      "Password  ·  Downloads  ·  2 people opened it",
    );
    expect(linkSummary(t, link({ peopleCount: 1, expiresAt: null }), { comments: false })).toBe(
      "Labels, stars, scribbles  ·  1 person opened it",
    );
    expect(
      linkSummary(t, link({ peopleCount: 0, expiresAt: null, mode: "presentation" }), {}),
    ).toBe("Nobody opened it yet");
  });
});
