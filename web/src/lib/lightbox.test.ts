// SPDX-License-Identifier: AGPL-3.0-only
import { createT } from "@/i18n";
import { describe, expect, it } from "vitest";
import {
  aspectOf,
  noteAnchor,
  relativeTime,
  shapePath,
  shortName,
  simplify,
  stripWindow,
} from "./lightbox";
import { neighbours } from "./lightboxData";

const t = createT("en");

describe("stripWindow", () => {
  const items = [...Array(20).keys()];
  it("keeps the current file in the middle and stays inside the list", () => {
    expect(stripWindow(items, 10)).toEqual({ items: [7, 8, 9, 10, 11, 12, 13], start: 7 });
    expect(stripWindow(items, 0).items).toEqual([0, 1, 2, 3, 4, 5, 6]);
    expect(stripWindow(items, 19).items).toEqual([13, 14, 15, 16, 17, 18, 19]);
    expect(stripWindow([1, 2], 1).items).toEqual([1, 2]);
  });
});

describe("texts", () => {
  const now = new Date("2026-12-12T12:00:00Z");
  it("tells how long ago", () => {
    expect(relativeTime(t, "2026-12-12T11:59:30Z", now)).toBe("just now");
    expect(relativeTime(t, "2026-12-12T11:58:00Z", now)).toBe("2 min ago");
    expect(relativeTime(t, "2026-12-12T09:00:00Z", now)).toBe("3 h ago");
    expect(relativeTime(t, "2026-12-08T12:00:00Z", now)).toBe("4 d ago");
  });
  it("shortens names as the screens do", () => {
    expect(shortName("Han Solo")).toBe("Han S.");
    expect(shortName("Leia O.")).toBe("Leia O.");
    expect(shortName("Rey")).toBe("Rey");
    expect(shortName("Lando Cal Rissian")).toBe("Lando Cal R.");
  });
});

describe("shapes", () => {
  it("thins out a stroke and keeps its end", () => {
    const pts: [number, number][] = [
      [0, 0],
      [0.001, 0],
      [0.01, 0],
      [0.0101, 0],
    ];
    expect(simplify(pts)).toEqual([
      [0, 0],
      [0.01, 0],
      [0.0101, 0],
    ]);
    const many = Array.from({ length: 5000 }, (_, i): [number, number] => [i / 5000, 0]);
    expect(simplify(many, 0).length).toBe(2000);
  });
  it("draws each kind of shape", () => {
    expect(
      shapePath(
        {
          type: "freehand",
          points: [
            [0, 0],
            [0.5, 1],
          ],
        },
        100,
        50,
      ),
    ).toBe("M0.0 0.0 L50.0 50.0");
    expect(
      shapePath(
        {
          type: "rect",
          points: [
            [0, 0],
            [1, 1],
          ],
        },
        10,
        10,
      ),
    ).toBe("M0 0 H10 V10 H0 Z");
    expect(
      shapePath(
        {
          type: "ellipse",
          points: [
            [0, 0],
            [1, 1],
          ],
        },
        10,
        10,
      ),
    ).toContain("A5 5");
    expect(
      shapePath(
        {
          type: "arrow",
          points: [
            [0, 0],
            [1, 0],
          ],
        },
        100,
        100,
      ),
    ).toMatch(/^M0 0 L100 0 M/);
    expect(shapePath({ type: "pin", points: [[0.5, 0.5]] }, 100, 100)).toContain("a8 8");
    expect(
      noteAnchor({
        type: "arrow",
        points: [
          [0, 0],
          [0.4, 0.6],
        ],
      }),
    ).toEqual([0.4, 0.6]);
    expect(aspectOf({ width: 300, height: 200 })).toBe(1.5);
    expect(aspectOf({})).toBe(1.5);
  });
});

describe("neighbours", () => {
  const asset = (i: number) => ({
    id: `a${i}`,
    shootId: "s",
    kind: "photo" as const,
    filename: `${i}`,
    state: "ready" as const,
    createdAt: "",
  });
  const pages = [
    { items: [1, 2, 3].map(asset), nextCursor: "p2", counts: { all: 5 } },
    { items: [4, 5].map(asset), nextCursor: null },
  ];
  const get = async <T>(path: string) => (path.includes("cursor=p2") ? pages[1] : pages[0]) as T;

  it("finds the file and its neighbours across pages", async () => {
    const n = await neighbours(get, "s", "sort=name&limit=200", { kind: "all" }, "a3");
    expect(n).toMatchObject({ index: 2, total: 5 });
    expect(n?.previous?.id).toBe("a2");
    // the last file of a page reads the next page for its next neighbour
    expect(n?.next?.id).toBe("a4");
    expect(n?.strip.map((a) => a.id)).toEqual(["a1", "a2", "a3", "a4", "a5"]);
  });
  it("gives up on a file the list does not have", async () => {
    expect(await neighbours(get, "s", "q", { kind: "all" }, "zz")).toBeNull();
  });
});
