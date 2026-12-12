// SPDX-License-Identifier: AGPL-3.0-only
import { createT } from "@/i18n";
import { describe, expect, it } from "vitest";
import { metaParts, monthYear } from "./presentation";

const t = createT("en");

describe("monthYear", () => {
  it("writes the month in English", () => {
    expect(monthYear("2026-06-12T10:00:00Z")).toBe("June 2026");
    expect(monthYear("2026-01-01T00:00:00Z")).toBe("January 2026");
  });
  it("is empty without a date or with a wrong one", () => {
    expect(monthYear(undefined)).toBeNull();
    expect(monthYear("not a date")).toBeNull();
  });
});

describe("metaParts", () => {
  it("lists client, month and the number of photos", () => {
    expect(
      metaParts(t, {
        clientName: "Tatooine Sports",
        shootDate: "2026-06-12T10:00:00Z",
        photos: 248,
        clips: 0,
      }),
    ).toEqual(["Tatooine Sports", "June 2026", "248 photos"]);
  });
  it("counts one photo and adds clips", () => {
    expect(metaParts(t, { shootDate: null, photos: 1, clips: 6 })).toEqual(["1 photo", "6 clips"]);
    expect(metaParts(t, { photos: 0, clips: 1 })).toEqual(["1 clip"]);
  });
  it("leaves out what is not known", () => {
    expect(metaParts(t, { photos: 0, clips: 0 })).toEqual([]);
  });
});
