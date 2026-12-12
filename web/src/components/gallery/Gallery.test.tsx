// SPDX-License-Identifier: AGPL-3.0-only
import type { Asset } from "@/api/types";
import { createT } from "@/i18n";
import { I18nProvider } from "@/i18n/provider";
import { en } from "@/i18n/en";
import { fireEvent, render, screen, within } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { AssetGrid, nextIndex } from "./AssetGrid";
import { FilterPanel } from "./FilterPanel";
import { GalleryHeader } from "./GalleryHeader";
import { GalleryViewProvider, ViewToggles } from "./GalleryView";

const push = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ push, refresh: vi.fn() }) }));

const t = createT("en");
const wrap = (ui: React.ReactNode) =>
  render(
    <I18nProvider locale="en" messages={en}>
      <GalleryViewProvider>{ui}</GalleryViewProvider>
    </I18nProvider>,
  );

const asset = (i: number, extra: Partial<Asset> = {}): Asset => ({
  id: `a${i}`,
  shootId: "s",
  kind: "photo",
  filename: `IMG_${i}.jpg`,
  state: "ready",
  createdAt: "2026-12-12T10:00:00Z",
  ...extra,
});

beforeEach(() => localStorage.clear());

describe("nextIndex", () => {
  it("moves by one or by a row and stays inside", () => {
    expect(nextIndex("ArrowRight", 0, 10, 4)).toBe(1);
    expect(nextIndex("ArrowDown", 1, 10, 4)).toBe(5);
    expect(nextIndex("ArrowDown", 8, 10, 4)).toBe(8);
    expect(nextIndex("ArrowLeft", 0, 10, 4)).toBe(0);
    expect(nextIndex("End", 2, 10, 4)).toBe(9);
    expect(nextIndex("Home", 7, 10, 4)).toBe(0);
    expect(nextIndex("a", 0, 10, 4)).toBeNull();
    expect(nextIndex("ArrowRight", 0, 0, 4)).toBeNull();
  });
});

describe("AssetGrid", () => {
  const page = {
    items: [
      asset(1, { review: { stars: 4, label: "green", likes: 3, comments: 2 } }),
      asset(2, { kind: "video", durationMs: 24_000 }),
      asset(3, { state: "processing" }),
    ],
  };
  it("describes each file, shows its marks and moves the selection with the keys", () => {
    wrap(<AssetGrid shootId="s" page={page} query="" emptyText="none" />);
    const tiles = within(screen.getByRole("list", { name: "Files" })).getAllByRole("button");
    expect(tiles[0]?.getAttribute("aria-label")).toBe(
      "IMG_1.jpg, green, 4 stars, 3 likes, 2 comments",
    );
    expect(tiles[1]?.getAttribute("aria-label")).toBe("IMG_2.jpg, Video, 0:24");
    expect(screen.getByText("Processing")).toBeTruthy();
    expect(screen.getByText("★★★★☆")).toBeTruthy();
    expect(screen.getByText("2 comments")).toBeTruthy();
    // only one tile is in the tab order
    expect(tiles.filter((b) => b.tabIndex === 0)).toHaveLength(1);
    fireEvent.click(tiles[0]!);
    fireEvent.keyDown(tiles[0]!, { key: "ArrowRight" });
    expect(tiles[1]?.getAttribute("aria-pressed")).toBe("true");
    expect(document.activeElement).toBe(tiles[1]);
  });
  it("opens the selected file with Enter or a double click", () => {
    wrap(<AssetGrid shootId="s" page={page} query="" emptyText="none" openBase="/open/" />);
    const tiles = within(screen.getByRole("list", { name: "Files" })).getAllByRole("button");
    fireEvent.click(tiles[0]!);
    fireEvent.keyDown(tiles[0]!, { key: "Enter" });
    expect(push).toHaveBeenLastCalledWith("/open/a1");
    fireEvent.doubleClick(tiles[1]!);
    expect(push).toHaveBeenLastCalledWith("/open/a2");
  });

  it("hides names and ratings when the view says so", () => {
    wrap(
      <>
        <ViewToggles />
        <AssetGrid shootId="s" page={page} query="" emptyText="none" />
      </>,
    );
    fireEvent.click(screen.getByRole("switch", { name: "Show ratings" }));
    expect(screen.queryByText("★★★★☆")).toBeNull();
    fireEvent.click(screen.getByRole("switch", { name: "Show file names" }));
    expect(screen.queryByText("IMG_1.jpg")).toBeNull();
    expect(JSON.parse(localStorage.getItem("sb.gallery.view") ?? "{}")).toEqual({
      names: false,
      ratings: false,
    });
  });
  it("says when nothing is there", () => {
    wrap(<AssetGrid shootId="s" page={{ items: [] }} query="" emptyText="Nothing" />);
    expect(screen.getByText("Nothing")).toBeTruthy();
  });
});

describe("FilterPanel", () => {
  const counts = {
    all: 3,
    starsFourUp: 1,
    labels: { green: 2 },
    flags: { yes: 1 },
    liked: 1,
    withComments: 0,
    video: 1,
  };
  it("links each filter with its number and marks the active one", () => {
    wrap(
      <FilterPanel
        t={t}
        shootId="s"
        query={{ filter: { kind: "label", label: "green" }, sort: "likes" }}
        counts={counts}
        activity={[]}
      />,
    );
    expect(screen.getByRole("link", { name: "All files 3" }).getAttribute("href")).toBe(
      "/shoots/s?sort=likes",
    );
    expect(screen.getByRole("link", { name: "Color labels 2" }).getAttribute("href")).toBe(
      "/shoots/s?f=labels&sort=likes",
    );
    const green = screen.getByRole("link", { name: "Label green (2)" });
    expect(green.getAttribute("aria-current")).toBe("true");
    expect(screen.getByRole("link", { name: "Likes" }).getAttribute("aria-current")).toBe("true");
    expect(screen.getByText(t("gallery.live.none"))).toBeTruthy();
  });
});

describe("GalleryHeader", () => {
  const withT = ({ children }: { children: React.ReactNode }) => (
    <I18nProvider locale="en" messages={en}>
      {children}
    </I18nProvider>
  );
  it("names the viewers only when there are some", () => {
    const { rerender } = render(
      <GalleryHeader
        t={t}
        name="Summer"
        badge="collaboration"
        viewers={[]}
        shootId="s"
        mode="collaboration"
        tools={{}}
      />,
      { wrapper: withT },
    );
    expect(screen.queryByText(/viewing now/)).toBeNull();
    rerender(
      <GalleryHeader
        t={t}
        name="Summer"
        badge="collaboration"
        viewers={["Leia O."]}
        shootId="s"
        mode="collaboration"
        tools={{}}
      />,
    );
    expect(screen.getByText("Leia O. is viewing now")).toBeTruthy();
    expect(screen.getByRole("heading", { name: "Summer" })).toBeTruthy();
    const all = screen.getByRole("link", { name: "Download all" });
    expect(all.getAttribute("href")).toBe("/v1/shoots/s/download");
    expect(all.hasAttribute("download")).toBe(true);
  });

  it("has nothing to download in a shoot without files", () => {
    render(
      <GalleryHeader
        t={t}
        name="Empty"
        badge={null}
        viewers={[]}
        shootId="s"
        mode="collaboration"
        tools={{}}
        hasFiles={false}
      />,
      { wrapper: withT },
    );
    expect(screen.queryByRole("link", { name: "Download all" })).toBeNull();
    expect(screen.getByRole("button", { name: "Download all" }).getAttribute("aria-disabled")).toBe(
      "true",
    );
  });
});
