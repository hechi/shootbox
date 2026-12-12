// SPDX-License-Identifier: AGPL-3.0-only
import type { ShareLink } from "@/api/types";
import { describe, expect, it } from "vitest";
import { shareFixture } from "./designFixtures";
import {
  activeClientLink,
  dateValue,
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
  const now = new Date("2026-12-12T12:00:00Z");
  it("takes the newest client link that works", () => {
    const links = [
      link({ id: "old", createdAt: "2026-11-01T00:00:00Z", expiresAt: null }),
      link({ id: "new", createdAt: "2026-12-01T00:00:00Z", expiresAt: "2027-01-01T00:00:00Z" }),
      link({ id: "gone", createdAt: "2026-12-10T00:00:00Z", revokedAt: "2026-12-11T00:00:00Z" }),
      link({ id: "run-out", createdAt: "2026-12-11T00:00:00Z", expiresAt: "2026-12-12T00:00:00Z" }),
      link({ id: "team", createdAt: "2026-12-12T00:00:00Z", role: "collaborator" }),
    ];
    expect(activeClientLink(links, now)?.id).toBe("new");
    expect(activeClientLink([], now)).toBeUndefined();
  });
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
