// SPDX-License-Identifier: AGPL-3.0-only
import type { Comment, Revision } from "@/api/types";
import { createT } from "@/i18n";
import { describe, expect, it } from "vitest";
import {
  addressesText,
  dayMonth,
  latestReady,
  openClientComments,
  parts,
  statusOf,
  versionByline,
  versionName,
} from "./versions";

const t = createT("en");
const rev = (number: number, extra: Partial<Revision> = {}): Revision => ({
  number,
  state: "ready",
  approved: false,
  status: "awaiting-approval",
  createdBy: "Han Solo",
  createdAt: "2026-12-05T10:00:00Z",
  ...extra,
});
const comment = (id: string, revision: number, extra: Partial<Comment> = {}): Comment => ({
  id,
  assetId: "a",
  revision,
  author: "Leia Organa",
  authorIsClient: true,
  body: "x",
  createdAt: "2026-12-06T10:00:00Z",
  ...extra,
});

describe("names and lines", () => {
  it("names versions and says when and by whom", () => {
    expect(versionName(t, { number: 3, label: "Retouched" })).toBe("V3  Retouched");
    expect(versionName(t, { number: 4 })).toBe("V4");
    expect(versionByline(t, rev(1))).toBe("5 Dec, uploaded");
    expect(versionByline(t, rev(2))).toBe("5 Dec, Han S.");
    expect(dayMonth("2026-12-10T23:00:00Z")).toMatch(/^1[01] Dec$/);
  });
  it("finds the newest finished version", () => {
    expect(latestReady([rev(1), rev(3, { state: "processing" }), rev(2)])?.number).toBe(2);
    expect(latestReady([])).toBeUndefined();
  });
});

describe("statusOf", () => {
  const revisions = [rev(1), rev(2), rev(3)];
  it("the newest version is awaiting approval, approved, or has changes requested", () => {
    expect(statusOf(rev(3), revisions, [])).toEqual({ kind: "awaiting" });
    expect(statusOf(rev(3, { status: "changes-requested" }), revisions, [])).toEqual({
      kind: "changes",
    });
    expect(statusOf(rev(3, { approved: true }), revisions, [])).toEqual({ kind: "approved" });
  });
  it("an earlier version shows where its requests were answered", () => {
    const comments = [
      comment("a", 1, { resolved: true, resolvedInRevision: 2 }),
      comment("b", 2, { resolved: true, resolvedInRevision: 3 }),
      comment("c", 2, { authorIsClient: false }),
    ];
    expect(statusOf(rev(1), revisions, comments)).toEqual({ kind: "resolved", number: 2 });
    // answered by the newest version, which is not approved yet: still open
    expect(statusOf(rev(2), revisions, comments)).toEqual({ kind: "changes" });
    const approved = [rev(1), rev(2), rev(3, { approved: true })];
    expect(statusOf(rev(2), approved, comments)).toEqual({ kind: "resolved", number: 3 });
    expect(statusOf(rev(2), revisions, [comment("d", 2)])).toEqual({ kind: "changes" });
    expect(statusOf(rev(1), revisions, [])).toBeNull();
  });
});

describe("answers", () => {
  it("tells which comments a version answers", () => {
    const comments = [
      comment("a", 2),
      comment("b", 2, { author: "Leia Organa" }),
      comment("c", 1, { author: "Lando" }),
    ];
    expect(addressesText(t, rev(3, { resolvesCommentIds: ["a"] }), comments)).toEqual([
      "✓ Addresses Leia's comment on V2",
    ]);
    expect(addressesText(t, rev(3, { resolvesCommentIds: ["a", "b", "c"] }), comments)).toEqual([
      "✓ Addresses Leia's 2 comments on V2",
      "✓ Addresses Lando's comment on V1",
    ]);
  });
  it("a new version answers the open client comments on the newest one", () => {
    const comments = [
      comment("a", 3),
      comment("b", 3, { resolved: true }),
      comment("c", 2),
      comment("d", 3, { authorIsClient: false }),
    ];
    expect(openClientComments(rev(3), comments)).toEqual(["a"]);
    expect(openClientComments(undefined, comments)).toEqual([]);
  });
  it("splits a file into parts", () => {
    expect(parts(10, 4)).toEqual([
      { number: 1, start: 0, end: 4 },
      { number: 2, start: 4, end: 8 },
      { number: 3, start: 8, end: 10 },
    ]);
    expect(parts(8, 8)).toEqual([{ number: 1, start: 0, end: 8 }]);
  });
});
