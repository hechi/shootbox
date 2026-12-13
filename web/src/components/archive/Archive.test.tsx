// SPDX-License-Identifier: AGPL-3.0-only
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { archiveFixture } from "@/lib/designFixtures";
import { act, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { Archive } from "./Archive";
import { ArchiveShoot } from "./ArchiveShoot";

const push = vi.fn();
const refresh = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ push, refresh }) }));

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

const wrap = (node: React.ReactNode) =>
  render(
    <I18nProvider locale="en" messages={en}>
      {node}
    </I18nProvider>,
  );

beforeEach(() => {
  push.mockReset();
  refresh.mockReset();
});
afterEach(() => vi.unstubAllGlobals());

const row = (name: string) => screen.getByText(name).closest("li") as HTMLElement;

describe("Archive", () => {
  it("lists the archived shoots with client, files and the day", () => {
    wrap(<Archive page={archiveFixture.page} role="owner" />);
    expect(screen.getByRole("heading", { name: "Archive" })).toBeTruthy();
    expect(row("Skywalker wedding").textContent).toContain(
      "Private client  ·  312 files  ·  Archived 3 Nov 2026",
    );
    expect(screen.getAllByRole("listitem")).toHaveLength(4);
  });

  it("restores a shoot as live as its mode says, and takes it off the list", async () => {
    const calls = stub(() => new Response("{}", { status: 200 }));
    wrap(<Archive page={archiveFixture.page} role="admin" />);
    await act(async () => {
      fireEvent.click(within(row("Skywalker wedding")).getByRole("button", { name: /Restore/ }));
    });
    await act(async () => {
      fireEvent.click(within(row("Food truck festival")).getByRole("button", { name: /Restore/ }));
    });
    expect(calls).toEqual([
      { url: "/v1/shoots/a1", method: "PATCH", body: { status: "presenting" } },
      { url: "/v1/shoots/a2", method: "PATCH", body: { status: "collaborating" } },
    ]);
    expect(screen.queryByText("Skywalker wedding")).toBeNull();
    expect(screen.getAllByRole("listitem")).toHaveLength(2);
    expect(refresh).toHaveBeenCalled();
  });

  it("asks before it deletes the files, and can be taken back", async () => {
    const calls = stub(() => new Response(null, { status: 204 }));
    wrap(<Archive page={archiveFixture.page} role="owner" />);
    fireEvent.click(
      within(row("Spring lookbook")).getByRole("button", { name: /Delete permanently/ }),
    );
    expect(calls).toEqual([]);
    expect(
      screen.getByText("Delete Spring lookbook and all its files? This cannot be undone."),
    ).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Cancel" }));
    expect(screen.queryByText(/This cannot be undone/)).toBeNull();
    fireEvent.click(
      within(row("Spring lookbook")).getByRole("button", { name: /Delete permanently/ }),
    );
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Delete files" }));
    });
    expect(calls).toEqual([{ url: "/v1/shoots/a3?purge=true", method: "DELETE", body: undefined }]);
    expect(screen.queryByText("Spring lookbook")).toBeNull();
  });

  it("shows a collaborator the list and no buttons", () => {
    wrap(<Archive page={archiveFixture.page} role="collaborator" />);
    expect(screen.getByText("Skywalker wedding")).toBeTruthy();
    expect(screen.queryByRole("button")).toBeNull();
  });

  it("says when it did not work and keeps the shoot", async () => {
    stub(() => new Response("{}", { status: 403 }));
    wrap(<Archive page={archiveFixture.page} role="owner" />);
    await act(async () => {
      fireEvent.click(within(row("Skywalker wedding")).getByRole("button", { name: /Restore/ }));
    });
    expect(screen.getByRole("alert").textContent).toBe("That did not work. Try again.");
    expect(screen.getByText("Skywalker wedding")).toBeTruthy();
  });

  it("loads the next page", async () => {
    const calls = stub(
      () =>
        new Response(
          JSON.stringify({
            items: [{ ...archiveFixture.page.items[0]!, id: "z9", name: "Older job" }],
          }),
          {
            status: 200,
          },
        ),
    );
    wrap(<Archive page={{ ...archiveFixture.page, nextCursor: "abc" }} role="owner" />);
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Show more" }));
    });
    expect(calls[0]!.url).toBe("/v1/shoots?status=archived&cursor=abc");
    expect(screen.getByText("Older job")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Show more" })).toBeNull();
  });

  it("says so when nothing is archived", () => {
    wrap(<Archive page={{ items: [] }} role="owner" />);
    expect(screen.getByText("No shoot is archived.")).toBeTruthy();
  });
});

describe("ArchiveShoot", () => {
  it("asks first, then archives and opens the archive", async () => {
    const calls = stub(() => new Response(null, { status: 204 }));
    wrap(<ArchiveShoot shootId="s1" />);
    fireEvent.click(screen.getByRole("button", { name: "Archive shoot" }));
    expect(calls).toEqual([]);
    expect(
      screen.getByText("Archive this shoot? Clients can no longer open its links."),
    ).toBeTruthy();
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Archive" }));
    });
    expect(calls).toEqual([{ url: "/v1/shoots/s1", method: "DELETE", body: undefined }]);
    expect(push).toHaveBeenCalledWith("/archive");
  });

  it("can be cancelled and says when the server refused", async () => {
    stub(() => new Response("{}", { status: 403 }));
    wrap(<ArchiveShoot shootId="s1" />);
    fireEvent.click(screen.getByRole("button", { name: "Archive shoot" }));
    fireEvent.click(screen.getByRole("button", { name: "Cancel" }));
    expect(screen.getByRole("button", { name: "Archive shoot" })).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Archive shoot" }));
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Archive" }));
    });
    expect(screen.getByRole("alert").textContent).toBe("That did not work. Try again.");
    expect(push).not.toHaveBeenCalled();
  });
});
