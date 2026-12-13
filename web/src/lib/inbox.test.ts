// SPDX-License-Identifier: AGPL-3.0-only
import type { Inbox, InboxItem } from "@/api/types";
import { createT } from "@/i18n";
import { describe, expect, it } from "vitest";
import {
  inboxHref,
  inboxQuery,
  inboxTitle,
  parseInboxFilter,
  personColor,
  replyHref,
  selectionHref,
  withoutItem,
} from "./inbox";

const t = createT("en");

const comment: InboxItem = {
  id: "c1",
  kind: "comment",
  actor: "Lando C.",
  shootId: "s1",
  shootName: "Summer campaign",
  assetId: "a1",
  assetName: "IMG_0406",
  text: "Can we crop tighter on the left?",
  at: "2026-12-14T11:46:00Z",
};
const selection: InboxItem = {
  id: "s9",
  kind: "selection",
  actor: "Leia O.",
  shootId: "s1",
  shootName: "Summer campaign",
  files: 12,
  at: "2026-12-14T10:00:00Z",
};
const inbox: Inbox = {
  items: [comment, selection],
  counts: { all: 2, comments: 1, selections: 1 },
};

describe("the filter", () => {
  it("is read from the address and falls back to all", () => {
    expect(parseInboxFilter("comment")).toBe("comment");
    expect(parseInboxFilter(["selection", "x"])).toBe("selection");
    expect(parseInboxFilter("nope")).toBe("all");
    expect(parseInboxFilter(undefined)).toBe("all");
  });
  it("makes the address and the API query", () => {
    expect(inboxHref("all")).toBe("/inbox");
    expect(inboxHref("comment")).toBe("/inbox?kind=comment");
    expect(inboxQuery("all")).toBe("");
    expect(inboxQuery("selection")).toBe("&kind=selection");
  });
});

describe("inboxTitle", () => {
  it("says what a comment and a selection are", () => {
    expect(inboxTitle(t, comment)).toBe(
      'Lando C. commented on IMG_0406: "Can we crop tighter on the left?"',
    );
    expect(inboxTitle(t, selection)).toBe("Leia O. sent a selection of 12 files");
    expect(inboxTitle(t, { ...selection, files: 1 })).toBe("Leia O. sent a selection of 1 file");
  });
});

describe("replyHref", () => {
  it("leads to the file, or to the shoot when there is none", () => {
    expect(replyHref(comment)).toBe("/shoots/s1/a/a1");
    expect(replyHref(selection)).toBe("/shoots/s1");
  });
});

describe("personColor", () => {
  it("gives a person the same colour every time", () => {
    expect(personColor("Leia O.")).toBe(personColor("Leia O."));
    expect(personColor("Leia O.")).toMatch(/^var\(--/);
  });
});

describe("withoutItem", () => {
  it("takes the item away and brings its count down", () => {
    expect(withoutItem(inbox, "c1")).toEqual({
      items: [selection],
      counts: { all: 1, comments: 0, selections: 1 },
    });
    expect(withoutItem(inbox, "s9").counts).toEqual({ all: 1, comments: 1, selections: 0 });
  });
  it("leaves an inbox alone that does not have the item", () => {
    expect(withoutItem(inbox, "zzz")).toBe(inbox);
  });
});

describe("selectionHref", () => {
  it("opens the shoot with the files of the sender, and with the whole shoot for an old entry", () => {
    expect(selectionHref({ ...selection, clientId: "c-leia" })).toBe(
      "/shoots/s1?f=client-c-leia&sent=2026-12-14T10%3A00%3A00Z",
    );
    expect(selectionHref(selection)).toBe("/shoots/s1");
  });
});
