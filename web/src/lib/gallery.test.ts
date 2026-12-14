// SPDX-License-Identifier: AGPL-3.0-only
import { createT } from "@/i18n";
import { describe, expect, it } from "vitest";
import {
  assetQuery,
  clientLine,
  countFor,
  formatDuration,
  galleryHref,
  parseGalleryQuery,
  starsText,
  toggleLabel,
  viewingText,
} from "./gallery";

describe("parseGalleryQuery", () => {
  it("reads every filter and falls back for unknown ones", () => {
    expect(parseGalleryQuery({})).toEqual({ filter: { kind: "all" }, sort: "name" });
    expect(parseGalleryQuery({ f: "label-green", sort: "likes" })).toEqual({
      filter: { kind: "label", labels: ["green"] },
      sort: "likes",
    });
    expect(parseGalleryQuery({ f: "flag-maybe" }).filter).toEqual({ kind: "flag", flag: "maybe" });
    expect(parseGalleryQuery({ f: "label-pink", sort: "size" })).toEqual({
      filter: { kind: "all" },
      sort: "name",
    });
    expect(parseGalleryQuery({ f: "clients" }).filter).toEqual({ kind: "clients" });
    expect(parseGalleryQuery({ f: "client-c-leia" }).filter).toEqual({
      kind: "clients",
      client: "c-leia",
    });
    expect(parseGalleryQuery({ f: "client-" }).filter).toEqual({ kind: "all" });
    expect(parseGalleryQuery({ f: `client-${"x".repeat(80)}` }).filter).toEqual({ kind: "all" });
    for (const f of ["stars", "labels", "liked", "comments", "video"]) {
      expect(parseGalleryQuery({ f }).filter).toEqual({ kind: f });
    }
  });
});

describe("assetQuery", () => {
  const q = (f: string, sort = "name") => assetQuery(parseGalleryQuery({ f, sort }));
  it("maps each filter to the API", () => {
    expect(q("all")).toBe("sort=name&limit=100");
    expect(q("stars", "date")).toBe("sort=date&limit=100&minStars=4");
    expect(q("labels")).toContain("hasLabel=true");
    expect(q("label-red")).toContain("labels=red");
    expect(q("flag-no")).toContain("flag=no");
    expect(q("liked")).toContain("liked=true");
    expect(q("comments")).toContain("hasComments=true");
    expect(q("video")).toContain("kind=video");
    expect(q("clients")).toContain("markedBy=clients");
    expect(q("client-c-leia")).toContain("markedBy=c-leia");
  });
});

describe("label filters", () => {
  it("reads one or several colors, in the order of the colors, and refuses anything else", () => {
    const f = (v: string) => parseGalleryQuery({ f: v }).filter;
    expect(f("label-red")).toEqual({ kind: "label", labels: ["red"] });
    expect(f("label-blue,red")).toEqual({ kind: "label", labels: ["red", "blue"] });
    expect(f("label-red,red")).toEqual({ kind: "all" });
    expect(f("label-red,pink")).toEqual({ kind: "all" });
    expect(f("label-")).toEqual({ kind: "all" });
    expect(f("label-red,")).toEqual({ kind: "all" });
  });

  it("asks the server for any of the colors and keeps them in the address", () => {
    const query = parseGalleryQuery({ f: "label-red,blue", sort: "likes" });
    expect(assetQuery(query)).toContain("labels=red%2Cblue");
    expect(galleryHref("s", query)).toBe("/shoots/s?f=label-red%2Cblue&sort=likes");
    expect(parseGalleryQuery({ f: "label-red,blue" }).filter).toEqual(query.filter);
  });

  it("switches a color on and off, and no color left is no filter", () => {
    const all = { kind: "all" } as const;
    const blue = toggleLabel(all, "blue");
    expect(blue).toEqual({ kind: "label", labels: ["blue"] });
    const both = toggleLabel(blue, "red");
    expect(both).toEqual({ kind: "label", labels: ["red", "blue"] });
    expect(toggleLabel(both, "blue")).toEqual({ kind: "label", labels: ["red"] });
    expect(toggleLabel(toggleLabel(both, "blue"), "red")).toEqual(all);
    // another filter is replaced
    expect(toggleLabel({ kind: "liked" }, "green")).toEqual({ kind: "label", labels: ["green"] });
  });

  it("knows the number of one color, and not of several, which overlap", () => {
    const counts = { all: 9, labels: { red: 2, blue: 3 } };
    expect(countFor({ kind: "label", labels: ["red"] }, counts)).toBe(2);
    expect(countFor({ kind: "label", labels: ["red", "blue"] }, counts)).toBe(0);
  });
});

describe("galleryHref", () => {
  it("keeps the other setting and leaves out defaults", () => {
    const query = parseGalleryQuery({ f: "liked", sort: "likes" });
    expect(galleryHref("s", query)).toBe("/shoots/s?f=liked&sort=likes");
    expect(galleryHref("s", query, { filter: { kind: "all" } })).toBe("/shoots/s?sort=likes");
    expect(galleryHref("s", query, { sort: "name" })).toBe("/shoots/s?f=liked");
  });
});

describe("countFor", () => {
  const counts = {
    all: 9,
    starsFourUp: 2,
    labels: { red: 1, green: 3 },
    labelled: 3, // a file with two colors is under both, so this is not the sum
    flags: { yes: 4 },
    liked: 5,
    withComments: 6,
    video: 7,
  };
  it("reads the counts, with the number of labelled files, not the sum of the colors", () => {
    expect(countFor({ kind: "all" }, counts)).toBe(9);
    expect(countFor({ kind: "labels" }, counts)).toBe(3);
    expect(countFor({ kind: "label", labels: ["blue"] }, counts)).toBe(0);
    expect(countFor({ kind: "flag", flag: "yes" }, counts)).toBe(4);
    expect(countFor({ kind: "video" }, counts)).toBe(7);
    expect(countFor({ kind: "all" }, undefined)).toBe(0);
    const withClients = {
      ...counts,
      markedByClients: 12,
      clients: [{ id: "c-leia", name: "Leia O.", files: 8 }],
    };
    expect(countFor({ kind: "clients" }, withClients)).toBe(12);
    expect(countFor({ kind: "clients", client: "c-leia" }, withClients)).toBe(8);
    expect(countFor({ kind: "clients", client: "c-x" }, withClients)).toBe(0);
  });
});

describe("small formats", () => {
  it("says what the clients chose on a file", () => {
    const yesNo = (f: string, n: number) => `${n} ${f}`;
    const split = () => "Split" as never;
    const base = {
      average: 4.3,
      rated: 3,
      likes: 3,
      labels: {},
      flags: { yes: 2, maybe: 1, no: 0 },
    };
    expect(clientLine(split, yesNo, base)).toBe("★ 4.3 · ♥ 3 · 2 yes");
    expect(clientLine(split, yesNo, { ...base, flags: { yes: 1, maybe: 1, no: 0 } })).toBe(
      "★ 4.3 · ♥ 3 · Split",
    );
    expect(clientLine(split, yesNo, { ...base, rated: 0, likes: 0, flags: {} })).toBeNull();
    expect(clientLine(split, yesNo, undefined)).toBeNull();
  });

  it("draws stars and rounds averages", () => {
    expect(starsText(4)).toBe("★★★★☆");
    expect(starsText(3.5)).toBe("★★★★☆");
    expect(starsText(0)).toBe("☆☆☆☆☆");
    expect(starsText(9)).toBe("★★★★★");
  });
  it("formats clip lengths", () => {
    expect(formatDuration(24_000)).toBe("0:24");
    expect(formatDuration(65_400)).toBe("1:05");
    expect(formatDuration(3_725_000)).toBe("1:02:05");
  });
  it("names who is viewing", () => {
    const t = createT("en");
    expect(viewingText(t, [])).toBeNull();
    expect(viewingText(t, ["Leia O."])).toBe("Leia O. is viewing now");
    expect(viewingText(t, ["Leia O.", "Rey"])).toBe("Leia O. and Rey are viewing now");
    expect(viewingText(t, ["Leia O.", "Rey", "Finn"])).toBe("Leia O. and 2 others are viewing now");
  });
});
