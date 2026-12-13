// SPDX-License-Identifier: AGPL-3.0-only
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { inboxFixture } from "@/lib/designFixtures";
import { act, fireEvent, render, screen, within } from "@testing-library/react";
import type { ReactNode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { Inbox } from "./Inbox";

const push = vi.fn();
const refresh = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ push, refresh }) }));
vi.mock("next/link", () => ({
  default: ({ href, children, ...rest }: { href: string; children: ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
}));

type Call = { url: string; method: string; body: unknown };

function stub(respond: (c: Call) => Response) {
  const calls: Call[] = [];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string, init?: RequestInit) => {
      const c = {
        url,
        method: init?.method ?? "GET",
        body: init?.body ? JSON.parse(String(init.body)) : undefined,
      };
      calls.push(c);
      return respond(c);
    }),
  );
  return calls;
}

function show(filter: "all" | "comment" | "selection" = "all", inbox = inboxFixture.inbox) {
  render(
    <I18nProvider locale="en" messages={en}>
      <Inbox inbox={inbox} filter={filter} now={inboxFixture.now} />
    </I18nProvider>,
  );
}

beforeEach(() => {
  push.mockReset();
  refresh.mockReset();
});
afterEach(() => vi.unstubAllGlobals());

const row = (text: RegExp) => screen.getByText(text).closest("li") as HTMLElement;

describe("Inbox", () => {
  it("lists what waits, with who, what, when and where", () => {
    show();
    expect(screen.getByRole("heading", { name: "Inbox" })).toBeTruthy();
    const first = row(/Lando C\. commented on IMG_0406/);
    expect(first.textContent).toContain('"Can we crop tighter on the left?"');
    expect(first.textContent).toContain("14 minutes ago");
    expect(first.textContent).toContain("Summer campaign");
    expect(row(/Leia O\. sent a selection of 12 files/).textContent).toContain("2 hours ago");
    expect(screen.getAllByRole("listitem")).toHaveLength(5);
  });

  it("shows the numbers on the filters and marks the one that is on", () => {
    show("comment");
    const nav = screen.getByRole("navigation", { name: "What is waiting" });
    expect(within(nav).getByRole("link", { name: "All 5" }).getAttribute("href")).toBe("/inbox");
    const comments = within(nav).getByRole("link", { name: "Comments 4" });
    expect(comments.getAttribute("href")).toBe("/inbox?kind=comment");
    expect(comments.getAttribute("aria-current")).toBe("true");
    expect(within(nav).getByRole("link", { name: "Selections 1" }).getAttribute("href")).toBe(
      "/inbox?kind=selection",
    );
  });

  it("leads Reply to the file", () => {
    show();
    const reply = within(row(/Lando C\./)).getByRole("link", { name: "Reply" });
    expect(reply.getAttribute("href")).toBe("/shoots/s1/a/a1");
  });

  it("resolves a comment: it leaves the list and the numbers go down", async () => {
    const calls = stub(() => new Response("{}", { status: 200 }));
    show();
    await act(async () => {
      fireEvent.click(within(row(/Lando C\./)).getByRole("button", { name: /Resolve/ }));
    });
    expect(calls).toEqual([{ url: "/v1/comments/i1", method: "PATCH", body: { resolved: true } }]);
    expect(screen.queryByText(/Lando C\./)).toBeNull();
    expect(screen.getByRole("link", { name: "All 4" })).toBeTruthy();
    expect(screen.getByRole("link", { name: "Comments 3" })).toBeTruthy();
    expect(refresh).toHaveBeenCalled();
  });

  it("opens a selection: it is dealt with and the shoot opens", async () => {
    const calls = stub(() => new Response(null, { status: 204 }));
    show();
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Open selection" }));
    });
    expect(calls).toEqual([{ url: "/v1/inbox/i2/done", method: "POST", body: undefined }]);
    expect(push).toHaveBeenCalledWith("/shoots/s1?f=client-c-leia&sent=2026-12-14T10%3A00%3A00Z");
    expect(screen.queryByText(/sent a selection/)).toBeNull();
  });

  it("says when it did not work and keeps the item", async () => {
    stub(() => new Response("{}", { status: 500 }));
    show();
    await act(async () => {
      fireEvent.click(within(row(/Lando C\./)).getByRole("button", { name: /Resolve/ }));
    });
    expect(screen.getByRole("alert").textContent).toBe("That did not work. Try again.");
    expect(screen.getByText(/Lando C\./)).toBeTruthy();
    expect(push).not.toHaveBeenCalled();
  });

  it("does not open the shoot when the selection could not be taken out", async () => {
    stub(() => new Response("{}", { status: 404 }));
    show();
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Open selection" }));
    });
    expect(push).not.toHaveBeenCalled();
    expect(screen.getByRole("alert")).toBeTruthy();
  });

  it("says so when nothing waits", () => {
    show("all", { items: [], counts: { all: 0, comments: 0, selections: 0 } });
    expect(screen.getByText("Nothing is waiting for you.")).toBeTruthy();
    expect(screen.queryByRole("list")).toBeNull();
  });
});
