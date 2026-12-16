// SPDX-License-Identifier: AGPL-3.0-only
import type { Branding } from "@/api/types";
import { describe, expect, it } from "vitest";
import {
  accentTextOk,
  draftOfLook,
  effectiveLook,
  emptyLook,
  isEmptyLook,
  isOwn,
  lookChanges,
} from "./galleryLook";

const studio: Branding = {
  theme: "dark",
  studioName: "Han Solo",
  accentColor: null,
  proofingCanvasBrightness: 50,
  showColorProfile: true,
};

describe("the draft of a look", () => {
  it("starts from what the gallery sets, and nothing set is empty", () => {
    expect(draftOfLook({})).toEqual(emptyLook);
    expect(isEmptyLook(draftOfLook({}))).toBe(true);
    const d = draftOfLook({
      galleryTitle: "The Millers",
      theme: "maritime",
      showColorProfile: false,
    });
    expect(d).toMatchObject({
      galleryTitle: "The Millers",
      theme: "maritime",
      showColorProfile: false,
    });
    expect(isEmptyLook(d)).toBe(false);
    expect(isEmptyLook({ ...emptyLook, galleryTitle: "  " })).toBe(true);
  });

  it("sends only what changed, and empty text or a null takes a field back", () => {
    const saved = draftOfLook({ studioName: "Solo Weddings", theme: "light" });
    expect(lookChanges(saved, saved)).toBeNull();
    expect(lookChanges(saved, { ...saved, studioName: "  Solo Weddings " })).toBeNull();
    expect(
      lookChanges(saved, {
        ...saved,
        galleryTitle: " The Millers ",
        studioName: "",
        theme: null,
        accentColor: "#ABCDEF",
        proofingCanvasBrightness: 70,
        showColorProfile: false,
      }),
    ).toEqual({
      galleryTitle: "The Millers",
      studioName: null,
      theme: null,
      accentColor: "#ABCDEF",
      proofingCanvasBrightness: 70,
      showColorProfile: false,
    });
  });

  it("accepts an empty accent or a hex color", () => {
    expect(accentTextOk("")).toBe(true);
    expect(accentTextOk(" #abcdef ")).toBe(true);
    expect(accentTextOk("#abc")).toBe(false);
    expect(accentTextOk("yellow")).toBe(false);
  });
});

describe("what clients see", () => {
  it("is the studio's look, with the name of the shoot, until the gallery sets something", () => {
    expect(effectiveLook(emptyLook, studio, "Summer")).toEqual({
      title: "Summer",
      studioName: "Han Solo",
      theme: "dark",
      accent: "#FFD84D",
      brightness: 50,
      showColorProfile: true,
    });
  });

  it("takes the gallery's values first, then the studio's accent, then the theme's own", () => {
    const own = draftOfLook({
      theme: "maritime",
      galleryTitle: "The Millers",
      proofingCanvasBrightness: 70,
    });
    expect(effectiveLook(own, studio, "Summer")).toMatchObject({
      title: "The Millers",
      theme: "maritime",
      accent: "#4DB8FF",
      brightness: 70,
    });
    expect(effectiveLook(own, { ...studio, accentColor: "#00FF00" }, "Summer").accent).toBe(
      "#00FF00",
    );
    expect(effectiveLook({ ...own, accentColor: "#e5483b" }, studio, "Summer").accent).toBe(
      "#E5483B",
    );
  });

  it("calls a field the gallery's own only when it differs from the studio's", () => {
    expect(isOwn(null, "dark")).toBe(false);
    expect(isOwn("dark", "dark")).toBe(false);
    expect(isOwn("light", "dark")).toBe(true);
    expect(isOwn(false, true)).toBe(true);
  });
});
