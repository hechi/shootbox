// SPDX-License-Identifier: AGPL-3.0-only
import type { ActivityEvent } from "@/api/types";
import { createT } from "@/i18n";
import { describe, expect, it } from "vitest";
import { activitySentence } from "./activity";

const t = createT("en");
const ev = (
  type: ActivityEvent["type"],
  data: Record<string, unknown> = {},
  count = 1,
): ActivityEvent => ({
  id: "e",
  type,
  shootId: "s",
  actor: "Leia O.",
  actorKind: "client",
  count,
  data: { asset: "IMG_0401.jpg", ...data },
  at: "2026-12-12T10:00:00Z",
});

describe("activitySentence", () => {
  it("tells marks, one or grouped", () => {
    expect(activitySentence(t, ev("review.changed", { fields: "labels:green" }, 3))).toBe(
      "Leia O. tagged 3 photos green.",
    );
    expect(activitySentence(t, ev("review.changed", { fields: "labels:none" }))).toBe(
      "Leia O. removed the labels of IMG_0401.jpg.",
    );
    expect(activitySentence(t, ev("review.changed", { fields: "labels:red+blue" }))).toBe(
      "Leia O. tagged IMG_0401.jpg red and blue.",
    );
    // entries from before photos could have several labels
    expect(activitySentence(t, ev("review.changed", { fields: "label:green" }))).toBe(
      "Leia O. tagged IMG_0401.jpg green.",
    );
    expect(activitySentence(t, ev("review.changed", { fields: "label:none" }))).toBe(
      "Leia O. removed the labels of IMG_0401.jpg.",
    );
    expect(activitySentence(t, ev("review.changed", { fields: "liked:true" }))).toBe(
      "Leia O. liked IMG_0401.jpg.",
    );
    expect(activitySentence(t, ev("review.changed", { fields: "liked:false" }))).toBe(
      "Leia O. took back the like of IMG_0401.jpg.",
    );
    expect(activitySentence(t, ev("review.changed", { fields: "stars", stars: "1" }))).toBe(
      "Leia O. rated IMG_0401.jpg 1 star.",
    );
    expect(activitySentence(t, ev("review.changed", { fields: "flag:maybe" }))).toBe(
      "Leia O. flagged IMG_0401.jpg maybe.",
    );
    expect(activitySentence(t, ev("review.changed", { fields: "stars,liked:true" }))).toBe(
      "Leia O. reviewed IMG_0401.jpg.",
    );
  });
  it("tells the other kinds", () => {
    expect(activitySentence(t, ev("comment.created"))).toBe("Leia O. commented on IMG_0401.jpg.");
    expect(activitySentence(t, ev("revision.created", { revision: "2" }))).toBe(
      "Leia O. added version 2 of IMG_0401.jpg.",
    );
    expect(activitySentence(t, ev("gallery.visited", { asset: undefined }))).toBe(
      "Leia O. opened the gallery.",
    );
    expect(activitySentence(t, ev("selection.sent", { files: 12 }))).toBe(
      "Leia O. sent a selection of 12 files.",
    );
    expect(activitySentence(t, ev("delivery.ready"))).toBe("Leia O. changed IMG_0401.jpg.");
  });
});
