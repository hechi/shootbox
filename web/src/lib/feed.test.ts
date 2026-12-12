// SPDX-License-Identifier: AGPL-3.0-only
import type { ActivityEvent } from "@/api/types";
import { createT } from "@/i18n";
import { activityFixture as f } from "@/lib/designFixtures";
import { describe, expect, it } from "vitest";
import {
  feedColor,
  feedContext,
  feedHref,
  feedQuery,
  feedTime,
  feedTitle,
  parseFeedFilter,
} from "./feed";

const t = createT("en");
const now = new Date(f.now);
const [tagged, commented, opened, downloaded, uploaded] = f.page.items as ActivityEvent[];

describe("feed lines", () => {
  it("say what happened as on screen 11", () => {
    expect(feedTitle(t, tagged!).text).toBe("Leia O. tagged 3 photos green in Summer campaign");
    expect(feedTitle(t, commented!).text).toBe("Lando C. commented on IMG_0406");
    expect(feedTitle(t, opened!).text).toBe("Naboo Couture opened Autumn lookbook");
    expect(feedTitle(t, downloaded!).text).toBe(
      "Skywalker family downloaded 48 files from Skywalker wedding",
    );
    expect(feedTitle(t, uploaded!).text).toBe(
      "Rey P. (team) uploaded 124 files to Food truck festival",
    );
  });
  it("tell a download of the whole shoot with the number of files", () => {
    const zip = {
      ...downloaded!,
      type: "shoot.downloaded",
      count: 1,
      data: { files: "248" },
    } as ActivityEvent;
    expect(feedTitle(t, zip).text).toBe(
      "Skywalker family downloaded 248 files from Skywalker wedding",
    );
    expect(feedColor("shoot.downloaded")).toBe("var(--info)");
  });
  it("give the time and the shoot, the team or how the shoot is shared", () => {
    expect(feedContext(t, tagged!, f.modes, now)).toBe("2 minutes ago  ·  Collaboration");
    expect(feedContext(t, commented!, f.modes, now)).toBe("14 minutes ago  ·  Summer campaign");
    expect(feedContext(t, downloaded!, f.modes, now)).toBe("Yesterday  ·  Presentation");
    expect(feedContext(t, uploaded!, f.modes, now)).toBe("Yesterday  ·  Team");
    // a shoot that is not in the list of shoots falls back to its name
    expect(feedContext(t, opened!, {}, now)).toBe("1 hour ago  ·  Autumn lookbook");
  });
  it("tell the time in words", () => {
    expect(feedTime(t, "2026-12-12T11:59:40Z", now)).toBe("Just now");
    expect(feedTime(t, "2026-12-12T11:59:00Z", now)).toBe("1 minute ago");
    expect(feedTime(t, "2026-12-12T09:00:00Z", now)).toBe("3 hours ago");
    expect(feedTime(t, "2026-12-09T12:00:00Z", now)).toBe("3 days ago");
    expect(feedTime(t, "2026-11-01T12:00:00Z", now)).toBe("1 Nov 2026");
  });
  it("lead to the file or the shoot and colour by kind", () => {
    expect(feedHref(commented!)).toBe("/shoots/summer/a/a6");
    expect(feedHref(tagged!)).toBe("/shoots/summer");
    expect(
      feedHref({ ...tagged!, shootId: undefined } as unknown as ActivityEvent),
    ).toBeUndefined();
    expect(feedColor("comment.created")).toBe("var(--no)");
    expect(feedColor("asset.uploaded")).toBe("var(--label-purple)");
  });
  it("read the filter", () => {
    expect(parseFeedFilter("me")).toBe("me");
    expect(parseFeedFilter(["clients"])).toBe("clients");
    expect(parseFeedFilter("nope")).toBe("everyone");
    expect(feedQuery("team")).toBe("actor=team");
    expect(feedQuery("everyone")).toBe("");
  });
});
