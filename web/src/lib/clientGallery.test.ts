// SPDX-License-Identifier: AGPL-3.0-only
import { describe, expect, it } from "vitest";
import {
  applyMarks,
  clientHref,
  initialOf,
  isMarked,
  keyAction,
  marksOf,
  toggled,
  type Marks,
} from "./clientGallery";

const none: Marks = { stars: 0, labels: [], flag: null, liked: false };

describe("marks", () => {
  it("reads a guest's review and tells what counts as selected", () => {
    expect(marksOf(undefined)).toEqual(none);
    expect(marksOf({ stars: 3.6, labels: ["green"], likes: 1 })).toEqual({
      stars: 4,
      labels: ["green"],
      flag: null,
      liked: true,
    });
    expect(isMarked(none)).toBe(false);
    expect(isMarked({ ...none, stars: 1 })).toBe(true);
    expect(isMarked({ ...none, labels: ["red"] })).toBe(true);
    expect(isMarked({ ...none, flag: "no" })).toBe(true);
    expect(isMarked({ ...none, liked: true })).toBe(true);
  });

  it("keeps the counts in step with one change", () => {
    const counts = { all: 9, starsFourUp: 1, labels: { green: 1 }, flags: {}, liked: 0, marked: 1 };
    const after = applyMarks(counts, none, { ...none, stars: 5, labels: ["red"], liked: true });
    expect(after).toMatchObject({
      starsFourUp: 2,
      liked: 1,
      marked: 2,
      labels: { green: 1, red: 1 },
    });
    const back = applyMarks(
      after,
      { ...none, stars: 5, labels: ["red"], liked: true },
      { ...none, labels: ["green"] },
    );
    expect(back).toMatchObject({
      starsFourUp: 1,
      liked: 0,
      marked: 2,
      labels: { green: 2, red: 0 },
    });
    // never below zero, and the input is not changed
    expect(applyMarks({ marked: 0 }, { ...none, liked: true }, none).marked).toBe(0);
    expect(counts.labels).toEqual({ green: 1 });
  });
});

describe("several labels", () => {
  it("switches a color on and off and keeps the order of the colors", () => {
    expect(toggled([], "blue")).toEqual(["blue"]);
    expect(toggled(["blue"], "red")).toEqual(["red", "blue"]);
    expect(toggled(["red", "blue"], "red")).toEqual(["blue"]);
    expect(toggled(["blue"], "blue")).toEqual([]);
  });

  it("reads all colors of a review and counts each of them", () => {
    expect(marksOf({ labels: ["red", "purple"] }).labels).toEqual(["red", "purple"]);
    const counts = { all: 5, labels: { red: 1, blue: 1 }, labelled: 1, flags: {}, marked: 2 };
    const after = applyMarks(
      counts,
      { ...none, labels: ["red", "blue"] },
      { ...none, labels: ["blue", "green"] },
    );
    expect(after.labels).toEqual({ red: 0, blue: 1, green: 1 });
    expect(after.labelled).toBe(1); // still one file with labels
    expect(applyMarks(counts, { ...none, labels: ["red"] }, none).labelled).toBe(0);
    expect(applyMarks(counts, none, { ...none, labels: ["red"] }).labelled).toBe(2);
    expect(after.marked).toBe(2);
    expect(applyMarks(counts, { ...none, labels: ["red"] }, none).marked).toBe(1);
  });
});

describe("small helpers", () => {
  it("builds filter addresses, initials and keys", () => {
    expect(clientHref("tok", { kind: "all" })).toBe("/s/tok");
    expect(clientHref("tok", { kind: "label", labels: ["blue"] })).toBe("/s/tok?f=label-blue");
    expect(initialOf(" leia O.")).toBe("L");
    expect(initialOf("")).toBe("?");
    expect(keyAction("4")).toEqual({ stars: 4 });
    expect(keyAction("0")).toEqual({ stars: 0 });
    expect(keyAction("h")).toEqual({ like: true });
    expect(keyAction("6")).toBeNull();
  });
});
