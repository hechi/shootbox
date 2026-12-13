// SPDX-License-Identifier: AGPL-3.0-only
import { describe, expect, it } from "vitest";
import { revisionQuery } from "./media";

describe("revisionQuery", () => {
  it("names the version of the file, and nothing when it is not known", () => {
    expect(revisionQuery({ currentRevision: 3 })).toBe("?revision=3");
    expect(revisionQuery({ currentRevision: 1 })).toBe("?revision=1");
    expect(revisionQuery({})).toBe("");
    expect(revisionQuery({ currentRevision: null })).toBe("");
    expect(revisionQuery({ currentRevision: 0 })).toBe("");
  });
});
