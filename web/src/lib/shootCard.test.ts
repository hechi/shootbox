// SPDX-License-Identifier: AGPL-3.0-only
import { describe, expect, it } from "vitest";
import { badgeOf, coverUrl, statusLineOf, type CardShoot } from "./shootCard";

const base: CardShoot = {
  id: "a",
  name: "A",
  mode: "collaboration",
  status: "collaborating",
  assetCount: 3,
};

describe("badgeOf", () => {
  it("shows Draft for a draft whatever its mode", () => {
    expect(badgeOf({ ...base, status: "draft", mode: "presentation" })).toBe("draft");
  });
  it("shows the mode otherwise", () => {
    expect(badgeOf(base)).toBe("collaboration");
    expect(badgeOf({ ...base, mode: "presentation" })).toBe("presentation");
  });
  it("shows nothing while files are uploading", () => {
    expect(badgeOf({ ...base, stats: { uploadProgress: 0.5 } })).toBeNull();
  });
});

describe("statusLineOf", () => {
  it("rounds the upload progress to a percent", () => {
    expect(statusLineOf({ ...base, stats: { uploadProgress: 0.644 } })).toEqual({
      kind: "uploading",
      percent: 64,
    });
  });
  it("says draft, delivered, password and activity", () => {
    expect(statusLineOf({ ...base, status: "draft" })).toEqual({ kind: "draft" });
    expect(statusLineOf({ ...base, status: "delivered", stats: { downloads: 3 } })).toEqual({
      kind: "delivered",
      downloads: 3,
    });
    expect(
      statusLineOf({ ...base, mode: "presentation", stats: { passwordProtected: true } }),
    ).toEqual({ kind: "password" });
    expect(statusLineOf({ ...base, stats: { likes: 4, selected: 2, comments: 1 } })).toEqual({
      kind: "activity",
      likes: 4,
      selected: 2,
      comments: 1,
    });
  });
  it("ignores a password on a collaboration", () => {
    expect(statusLineOf({ ...base, stats: { passwordProtected: true } }).kind).toBe("activity");
  });
});

describe("coverUrl", () => {
  it("points at the thumbnail of the cover", () => {
    expect(coverUrl({ ...base, coverAssetId: "x" })).toBe("/v1/assets/x/renditions/thumb");
    expect(coverUrl(base)).toBeUndefined();
  });
});
