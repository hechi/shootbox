// SPDX-License-Identifier: AGPL-3.0-only
import { describe, expect, it } from "vitest";
import { defaultAccent, logoLines, onAccent, themes } from "./brand";

describe("onAccent", () => {
  it("puts dark text on a light accent and white text on a dark one", () => {
    expect(onAccent("#FFD84D")).toBe("#111111");
    expect(onAccent("#4DB8FF")).toBe("#111111");
    expect(onAccent("#1A1AE6")).toBe("#ffffff");
    expect(onAccent("#6d28d9")).toBe("#ffffff");
    expect(onAccent("#ffffff")).toBe("#111111");
    expect(onAccent("#000000")).toBe("#ffffff");
  });
  it("takes dark text for something that is not a color", () => {
    expect(onAccent("yellow")).toBe("#111111");
  });
});

describe("themes", () => {
  it("lists the four looks with an accent for each", () => {
    expect(themes).toEqual(["dark", "light", "light-gray", "maritime"]);
    expect(defaultAccent.maritime).toBe("#4DB8FF");
    expect(defaultAccent.dark).toBe("#FFD84D");
  });
});

describe("logoLines", () => {
  it("breaks the name after the first word", () => {
    expect(logoLines("Han Solo")).toEqual(["Han", "Solo"]);
    expect(logoLines("  Rebel Photo Studio ")).toEqual(["Rebel", "Photo Studio"]);
    expect(logoLines("Rebel")).toEqual(["Rebel"]);
    expect(logoLines("  ")).toEqual([]);
  });
});
