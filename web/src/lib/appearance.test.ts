// SPDX-License-Identifier: AGPL-3.0-only
import type { Branding } from "@/api/types";
import { describe, expect, it } from "vitest";
import { accentOf, changes, chosenAccent, draftOf } from "./appearance";

const saved: Branding = {
  theme: "dark",
  studioName: "Han Solo",
  proofingCanvasBrightness: 56,
  showColorProfile: true,
  softProof: false,
  clientsMayChangeTheme: false,
};

describe("draftOf", () => {
  it("reads what the server has and leaves the accent open while none is chosen", () => {
    expect(draftOf(saved)).toEqual({
      theme: "dark",
      accentColor: null,
      studioName: "Han Solo",
      proofingCanvasBrightness: 56,
      showColorProfile: true,
    });
    expect(draftOf({ theme: "light" }).proofingCanvasBrightness).toBe(50);
  });
});

describe("accentOf", () => {
  it("is the chosen accent, or the one of the theme", () => {
    expect(accentOf({ theme: "dark", accentColor: null })).toBe("#FFD84D");
    expect(accentOf({ theme: "maritime", accentColor: null })).toBe("#4DB8FF");
    expect(accentOf({ theme: "maritime", accentColor: "#e5483b" })).toBe("#E5483B");
  });
});

describe("changes", () => {
  const d = draftOf(saved);
  it("is empty when nothing differs", () => {
    expect(changes(d, { ...d })).toBeNull();
    expect(changes(d, { ...d, studioName: "  Han Solo " })).toBeNull();
  });
  it("names only what differs", () => {
    expect(changes(d, { ...d, theme: "light-gray", proofingCanvasBrightness: 40 })).toEqual({
      theme: "light-gray",
      proofingCanvasBrightness: 40,
    });
    expect(changes(d, { ...d, showColorProfile: false })).toEqual({ showColorProfile: false });
  });
  it("sends null to give the accent or the name back", () => {
    const chosen = { ...d, accentColor: "#AA0000" };
    expect(changes(chosen, { ...chosen, accentColor: null })).toEqual({ accentColor: null });
    expect(changes(d, { ...d, studioName: "   " })).toEqual({ studioName: null });
    expect(changes(d, { ...d, accentColor: "#AA0000" })).toEqual({ accentColor: "#AA0000" });
  });
});

describe("chosenAccent", () => {
  it("takes the theme's own accent for none chosen, and any other as it is", () => {
    expect(chosenAccent("dark", "#ffd84d")).toBeNull();
    expect(chosenAccent("maritime", "#4db8ff")).toBeNull();
    expect(chosenAccent("maritime", "#ffd84d")).toBe("#FFD84D");
    expect(chosenAccent("dark", "#e5483b")).toBe("#E5483B");
  });
});
