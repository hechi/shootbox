// SPDX-License-Identifier: AGPL-3.0-only
import type { EventPage } from "@/api/types";
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { activityFixture as f } from "@/lib/designFixtures";
import { act, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { ActivityFeed } from "./ActivityFeed";

const refresh = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ refresh, push: vi.fn() }) }));

const show = (page: EventPage = f.page) =>
  render(
    <I18nProvider locale="en" messages={en}>
      <ActivityFeed page={page} filter="clients" modes={f.modes} now={f.now} />
    </I18nProvider>,
  );

afterEach(() => {
  vi.unstubAllGlobals();
  refresh.mockReset();
});

describe("ActivityFeed", () => {
  it("lists the entries with links and marks the unread ones", () => {
    show();
    expect(screen.getByRole("link", { name: "Clients" }).getAttribute("aria-current")).toBe("true");
    expect(screen.getByRole("link", { name: "Everyone" }).getAttribute("href")).toBe("/activity");
    expect(screen.getAllByRole("img", { name: "Unread" })).toHaveLength(3);
    expect(
      screen.getByRole("link", { name: /Lando C\. commented on IMG_0406/ }).getAttribute("href"),
    ).toBe("/shoots/summer/a/a6");
  });

  it("marks everything as read", async () => {
    const fetch = vi.fn(async () => new Response(null, { status: 204 }));
    vi.stubGlobal("fetch", fetch);
    show();
    await act(async () =>
      fireEvent.click(screen.getByRole("button", { name: "Mark all as read" })),
    );
    expect(fetch).toHaveBeenCalledWith("/v1/activity/read", { method: "POST" });
    expect(screen.queryAllByRole("img", { name: "Unread" })).toHaveLength(0);
    expect(screen.getByRole("button", { name: "Mark all as read" })).toHaveProperty(
      "disabled",
      true,
    );
    expect(refresh).toHaveBeenCalled();
  });

  it("loads more with the same filter", async () => {
    const next = { ...f.page.items[0]!, id: "f9", actor: "Finn" };
    const fetch = vi.fn(
      async () =>
        new Response(JSON.stringify({ items: [next], nextCursor: null }), { status: 200 }),
    );
    vi.stubGlobal("fetch", fetch);
    show({ ...f.page, nextCursor: "c1" });
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Show more" })));
    expect(fetch).toHaveBeenCalledWith("/v1/activity?cursor=c1&actor=clients");
    expect(screen.getByText(/^Finn tagged/)).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Show more" })).toBeNull();
  });

  it("says when nothing happened", () => {
    show({ items: [], unread: 0 });
    expect(screen.getByText("Nothing has happened yet.")).toBeTruthy();
  });
});
