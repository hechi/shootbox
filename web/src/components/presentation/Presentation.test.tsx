// SPDX-License-Identifier: AGPL-3.0-only
import type { Asset, AssetPage } from "@/api/types";
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { act, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { Presentation } from "./Presentation";

const photo = (n: number): Asset => ({
  id: `p${n}`,
  shootId: "s",
  kind: "photo",
  filename: `IMG_${n}.jpg`,
  state: "ready",
  width: 300,
  height: 200,
  createdAt: "2026-12-12T10:00:00Z",
});

function show(page: AssetPage, props: Partial<Parameters<typeof Presentation>[0]> = {}) {
  return render(
    <I18nProvider locale="en" messages={en}>
      <Presentation
        token="tok"
        shootId="s"
        studioName="Han Solo"
        shootName="Summer campaign"
        clientName="Tatooine Sports"
        shootDate="2026-06-12T10:00:00Z"
        coverAssetId="p1"
        page={page}
        apiQuery="sort=name&limit=100"
        {...props}
      />
    </I18nProvider>,
  );
}

afterEach(() => vi.unstubAllGlobals());

describe("Presentation", () => {
  const page: AssetPage = { items: [photo(1), photo(2)], nextCursor: null, counts: { all: 2 } };

  it("shows the studio, the name, the facts and the photos that open the lightbox", () => {
    show(page);
    expect(screen.getByRole("heading", { level: 1 }).textContent).toBe("Summer campaign");
    expect(screen.getByText("Han Solo")).toBeTruthy();
    expect(screen.getByText("Tatooine Sports")).toBeTruthy();
    expect(screen.getByText("June 2026")).toBeTruthy();
    expect(screen.getByText("2 photos")).toBeTruthy();
    expect(screen.getByRole("link", { name: "View gallery" }).getAttribute("href")).toBe("#photos");
    const links = screen.getAllByRole("link", { name: /^IMG_/ });
    expect(links.map((l) => l.getAttribute("href"))).toEqual(["/s/tok/a/p1", "/s/tok/a/p2"]);
    // the cover is the file the shoot names
    expect(document.querySelector("header img")?.getAttribute("src")).toBe(
      "/g/v1/assets/p1/renditions/preview",
    );
  });

  it("offers the ZIP only when the link allows downloads", () => {
    const { unmount } = show(page);
    expect(screen.queryByText(/download/i)).toBeNull();
    unmount();
    show(page, { canDownload: true });
    for (const name of ["Download", "Download all"]) {
      const a = screen.getByRole("link", { name });
      expect(a.getAttribute("href")).toBe("/g/v1/shoots/s/download");
      expect(a.hasAttribute("download")).toBe(true);
    }
  });

  it("copies the link of the page", async () => {
    const writeText = vi.fn(async () => {});
    Object.defineProperty(navigator, "clipboard", { value: { writeText }, configurable: true });
    show(page);
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Share" })));
    expect(writeText).toHaveBeenCalledWith(`${window.location.origin}/s/tok`);
    expect(screen.getByRole("button", { name: "Link copied" })).toBeTruthy();
  });

  it("loads the next page, and tells when it could not", async () => {
    const more: AssetPage = { items: [photo(3)], nextCursor: null };
    const fetchMock = vi
      .fn()
      .mockResolvedValueOnce(new Response("{}", { status: 500 }))
      .mockResolvedValueOnce(new Response(JSON.stringify(more), { status: 200 }));
    vi.stubGlobal("fetch", fetchMock);
    show({ items: [photo(1), photo(2)], nextCursor: "c2", counts: { all: 3 } });
    await act(async () =>
      fireEvent.click(screen.getByRole("button", { name: "Show more photos" })),
    );
    expect(screen.getByRole("alert").textContent).toBe(
      "More photos could not be loaded. Try again.",
    );
    expect(fetchMock.mock.calls[0]![0]).toBe("/g/v1/shoots/s/assets?sort=name&limit=100&cursor=c2");
    await act(async () =>
      fireEvent.click(screen.getByRole("button", { name: "Show more photos" })),
    );
    expect(screen.getAllByRole("link", { name: /^IMG_/ })).toHaveLength(3);
    expect(screen.queryByRole("button", { name: "Show more photos" })).toBeNull();
  });

  it("works without a cover or a client name", () => {
    show(
      { items: [], nextCursor: null, counts: { all: 0 } },
      { coverAssetId: null, clientName: null, shootDate: null },
    );
    expect(document.querySelector("header img")).toBeNull();
    expect(screen.getByRole("heading", { level: 1 }).textContent).toBe("Summer campaign");
  });
});
