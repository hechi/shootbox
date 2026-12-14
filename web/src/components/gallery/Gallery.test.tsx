// SPDX-License-Identifier: AGPL-3.0-only
import type { Asset } from "@/api/types";
import { createT } from "@/i18n";
import { I18nProvider } from "@/i18n/provider";
import { en } from "@/i18n/en";
import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { AssetGrid, nextIndex } from "./AssetGrid";
import { ClientBanner } from "./ClientBanner";
import type { GalleryFilter } from "@/lib/gallery";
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
      asset(1, { review: { stars: 4, labels: ["green"], likes: 3, comments: 2 } }),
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
  it("shows one dot for each color label and names them all", () => {
    const several = {
      items: [
        asset(1, { review: { stars: 0, labels: ["green", "blue"] } }),
        asset(2, { review: { stars: 0, labels: [] } }),
      ],
    };
    wrap(<AssetGrid shootId="s" page={several} query="" emptyText="none" />);
    const tiles = within(screen.getByRole("list", { name: "Files" })).getAllByRole("button");
    expect(tiles[0]?.getAttribute("aria-label")).toBe("IMG_1.jpg, green, blue");
    expect(tiles[0]?.querySelectorAll("[class*=label]:not([class*=labels])")).toHaveLength(2);
    expect(tiles[1]?.querySelectorAll("[class*=label]")).toHaveLength(0);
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
    labelled: 2,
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
        query={{ filter: { kind: "label", labels: ["green"] }, sort: "likes" }}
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

describe("FilterPanel color dots", () => {
  const counts = { all: 3, labels: { red: 1, green: 2, blue: 1 } };
  const panel = (filter: GalleryFilter) =>
    wrap(
      <FilterPanel
        t={t}
        shootId="s"
        query={{ filter, sort: "name" }}
        counts={counts}
        activity={[]}
      />,
    );

  it("adds a color to the filter, and every color on shows the files that have any of them", () => {
    panel({ kind: "label", labels: ["red"] });
    const href = (name: string) => screen.getByRole("link", { name }).getAttribute("href");
    // red is on, blue is added, red switches off, and the others stay in the order of the colors
    expect(href("Label blue (1)")).toBe("/shoots/s?f=label-red%2Cblue");
    expect(href("Label green (2)")).toBe("/shoots/s?f=label-red%2Cgreen");
    expect(href("Label red (1)")).toBe("/shoots/s");
    expect(screen.getByRole("link", { name: "Label red (1)" }).getAttribute("aria-current")).toBe(
      "true",
    );
    expect(
      screen.getByRole("link", { name: "Label blue (1)" }).getAttribute("aria-current"),
    ).toBeNull();
  });

  it("starts a filter from one color, and says which ones are on", () => {
    panel({ kind: "all" });
    expect(screen.queryByText(/^Color labels:/)).toBeNull();
    expect(screen.getByRole("link", { name: "Label purple (0)" }).getAttribute("href")).toBe(
      "/shoots/s?f=label-purple",
    );
    cleanup();
    panel({ kind: "label", labels: ["red", "blue"] });
    expect(screen.getByText("Color labels: Red or Blue")).toBeTruthy();
    expect(screen.getByRole("link", { name: "Label blue (1)" }).getAttribute("href")).toBe(
      "/shoots/s?f=label-red",
    );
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

describe("the clients' files", () => {
  const counts = {
    all: 20,
    markedByClients: 12,
    clients: [
      { id: "c-leia", name: "Leia O.", files: 12 },
      { id: "c-lando", name: "Lando C.", files: 5 },
    ],
  };
  const query = { filter: { kind: "clients", client: "c-leia" }, sort: "name" } as const;

  it("lists the row with its count, and keeps it lit for one client", () => {
    wrap(<FilterPanel t={t} shootId="s" query={query} counts={counts} activity={[]} />);
    const row = screen.getByRole("link", { name: /Marked by clients/ });
    expect(row.textContent).toContain("12");
    expect(row.getAttribute("aria-current")).toBe("true");
  });

  it("leaves the row out when no client marked anything", () => {
    wrap(
      <FilterPanel
        t={t}
        shootId="s"
        query={{ filter: { kind: "all" }, sort: "name" }}
        counts={{ all: 20, markedByClients: 0, clients: [] }}
        activity={[]}
      />,
    );
    expect(screen.queryByRole("link", { name: /Marked by clients/ })).toBeNull();
  });

  it("names the sender, links each client, and writes what they chose under the files", () => {
    wrap(
      <>
        <ClientBanner
          t={t}
          shootId="s"
          query={query}
          counts={counts}
          sentAt="2026-12-12T21:40:00Z"
        />
        <AssetGrid
          shootId="s"
          page={{
            items: [
              asset(1, {
                review: {
                  stars: 0,
                  likes: 0,
                  comments: 0,
                  clients: {
                    average: 4.3,
                    rated: 3,
                    likes: 3,
                    labels: {},
                    flags: { yes: 2, maybe: 0, no: 0 },
                  },
                },
              } as never),
            ],
          }}
          query=""
          emptyText="none"
          clientView
        />
      </>,
    );
    expect(screen.getByText("Leia O. sent a selection")).toBeTruthy();
    expect(screen.getByText(/12 files/)).toBeTruthy();
    expect(screen.getByRole("link", { name: "Everyone" }).getAttribute("href")).toBe(
      "/shoots/s?f=clients",
    );
    expect(screen.getByRole("link", { name: "Lando C." }).getAttribute("href")).toBe(
      "/shoots/s?f=client-c-lando",
    );
    expect(screen.getByRole("link", { name: "Leia O." }).getAttribute("aria-current")).toBe("true");
    expect(screen.getByRole("link", { name: "Show all files" }).getAttribute("href")).toBe(
      "/shoots/s",
    );
    expect(screen.getByText("★ 4.3 · ♥ 3 · 2 Yes")).toBeTruthy();
  });

  it("is not shown for other filters", () => {
    wrap(
      <ClientBanner
        t={t}
        shootId="s"
        query={{ filter: { kind: "all" }, sort: "name" }}
        counts={counts}
      />,
    );
    expect(screen.queryByRole("navigation", { name: "Show the files of" })).toBeNull();
  });
});
