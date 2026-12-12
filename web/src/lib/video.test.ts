// SPDX-License-Identifier: AGPL-3.0-only
import type { Annotation, Comment } from "@/api/types";
import { describe, expect, it } from "vitest";
import {
  commentTimecode,
  dragRange,
  fraction,
  markers,
  nextSpeed,
  onShow,
  visibleAnnotations,
} from "./video";

const comment = (id: string, timecode?: { startMs: number; endMs?: number }) =>
  ({
    id,
    assetId: "a",
    author: "x",
    body: "b",
    createdAt: "2026-12-12T10:00:00Z",
    timecode,
  }) as Comment;
const drawing = (id: string, timecode?: { startMs: number; endMs?: number }) =>
  ({
    id,
    assetId: "a",
    author: "x",
    createdAt: "2026-12-12T10:00:00Z",
    shape: { type: "pin", points: [[0.5, 0.5]] },
    timecode,
  }) as Annotation;

describe("speed and position", () => {
  it("cycles the playback speed and comes back to 1×", () => {
    expect([1, 1.5, 2, 0.5].map((r) => nextSpeed(r))).toEqual([1.5, 2, 0.5, 1]);
    expect(nextSpeed(3)).toBe(1);
  });
  it("places a time on the track and keeps it inside", () => {
    expect(fraction(6000, 24000)).toBe(0.25);
    expect(fraction(-5, 24000)).toBe(0);
    expect(fraction(30000, 24000)).toBe(1);
    expect(fraction(1000, 0)).toBe(0);
  });
});

describe("selecting a section", () => {
  it("takes a drag in either direction", () => {
    expect(dragRange(0.5, 0.25, 24000)).toEqual({ startMs: 6000, endMs: 12000 });
    expect(dragRange(0.25, 0.5, 24000)).toEqual({ startMs: 6000, endMs: 12000 });
  });
  it("takes a short drag for a click", () => {
    expect(dragRange(0.5, 0.503, 24000)).toBeNull();
  });
  it("sends a range, or the moment now, kept inside the clip", () => {
    expect(commentTimecode({ startMs: 7000, endMs: 9000 }, 1000, 24000)).toEqual({
      startMs: 7000,
      endMs: 9000,
    });
    expect(commentTimecode(null, 7400, 24000)).toEqual({ startMs: 7400 });
    expect(commentTimecode(null, 24000, 24000)).toEqual({ startMs: 23999 });
    expect(commentTimecode({ startMs: 22000, endMs: 30000 }, 0, 24000)).toEqual({
      startMs: 22000,
      endMs: 23999,
    });
  });
});

describe("what shows when", () => {
  it("shows a point for two seconds and a range for its length", () => {
    expect(onShow({ startMs: 7000 }, 7000)).toBe(true);
    expect(onShow({ startMs: 7000 }, 8999)).toBe(true);
    expect(onShow({ startMs: 7000 }, 9500)).toBe(false);
    expect(onShow({ startMs: 7000 }, 6900)).toBe(false);
    expect(onShow({ startMs: 7000, endMs: 12000 }, 11000)).toBe(true);
    expect(onShow(undefined, 0)).toBe(false);
  });
  it("shows the drawings of this moment, and those without a time always", () => {
    const items = [drawing("a", { startMs: 7000 }), drawing("b", { startMs: 15000 }), drawing("c")];
    expect(visibleAnnotations(items, 7500).map((x) => x.id)).toEqual(["a", "c"]);
    expect(visibleAnnotations(items, 15500).map((x) => x.id)).toEqual(["b", "c"]);
  });
  it("marks comments and drawings on the track in time order, and leaves out those without a time", () => {
    const list = markers(
      [comment("c1", { startMs: 15000 }), comment("c2"), comment("c3", { startMs: 6000 })],
      [drawing("n1", { startMs: 12000 })],
      24000,
    );
    expect(list).toEqual([
      { id: "c3", at: 0.25, kind: "comment" },
      { id: "n1", at: 0.5, kind: "annotation" },
      { id: "c1", at: 0.625, kind: "comment" },
    ]);
  });
});
