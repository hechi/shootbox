// SPDX-License-Identifier: AGPL-3.0-only
import type { Collection } from "@/api/types";
import { createT } from "@/i18n";
import { describe, expect, it } from "vitest";
import { bumped, collectionLine, collectionSummary, menuPosition } from "./collections";

const t = createT("en");
const c = (over: Partial<Collection> = {}): Collection => ({
  id: "c1",
  name: "Portfolio 2026",
  photoCount: 48,
  shootCount: 9,
  coverAssetIds: [],
  createdAt: "2026-01-10T12:00:00Z",
  updatedAt: "2026-12-12T12:00:00Z",
  ...over,
});

describe("collectionLine", () => {
  it("tells the photos and when it changed", () => {
    const now = new Date("2026-12-14T12:00:00Z");
    expect(collectionLine(t, c(), now)).toBe("48 photos  ·  Updated 2 days ago");
    expect(collectionLine(t, c({ photoCount: 1, updatedAt: "2026-11-01T12:00:00Z" }), now)).toBe(
      "1 photo  ·  Updated 1 Nov 2026",
    );
  });
});

describe("collectionSummary", () => {
  it("tells the photos and the shoots they come from", () => {
    expect(collectionSummary(t, c())).toBe("48 photos from 9 shoots");
    expect(collectionSummary(t, c({ photoCount: 1, shootCount: 1 }))).toBe("1 photo from 1 shoot");
    expect(collectionSummary(t, c({ photoCount: 0, shootCount: 0 }))).toBe("No photos yet");
  });
});

describe("menuPosition", () => {
  const win = { width: 1440, height: 900 };
  it("opens to the right of the picture, level with its top", () => {
    expect(menuPosition({ left: 574, top: 340, right: 824, bottom: 530 }, win)).toEqual({
      left: 840,
      top: 340,
    });
  });
  it("opens to the left when there is no room on the right", () => {
    expect(menuPosition({ left: 1122, top: 104, right: 1372, bottom: 294 }, win)).toEqual({
      left: 826,
      top: 104,
    });
  });
  it("stays inside the window at the bottom", () => {
    expect(menuPosition({ left: 300, top: 800, right: 550, bottom: 990 }, win).top).toBe(584);
  });
});

describe("bumped", () => {
  it("changes the count of one collection and never goes below none", () => {
    const list = [c(), c({ id: "c2", photoCount: 0 })];
    expect(bumped(list, "c1", 1)[0]!.photoCount).toBe(49);
    expect(bumped(list, "c2", -1)[1]!.photoCount).toBe(0);
    expect(bumped(list, "c1", 1)[1]).toBe(list[1]);
  });
});
