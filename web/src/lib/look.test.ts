// SPDX-License-Identifier: AGPL-3.0-only
import { describe, expect, it } from "vitest";
import { defaultLook, lookStyle } from "./look";

describe("lookStyle", () => {
  it("leaves the theme's own accent when none was chosen", () => {
    expect(lookStyle(defaultLook)).toBeUndefined();
    expect(lookStyle({ theme: "maritime", accentColor: null })).toBeUndefined();
  });

  it("sets the accent and dark text on a light accent", () => {
    expect(lookStyle({ theme: "dark", accentColor: "#FFD84D" })).toEqual({
      "--accent": "#FFD84D",
      "--on-accent": "#111111",
    });
  });

  it("uses white text on a dark accent", () => {
    expect(lookStyle({ theme: "light", accentColor: "#112233" })).toMatchObject({
      "--on-accent": "#ffffff",
    });
  });
});
