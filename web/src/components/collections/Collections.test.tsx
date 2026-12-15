// SPDX-License-Identifier: AGPL-3.0-only
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { collectionFixture, collectionsFixture } from "@/lib/designFixtures";
import { act, fireEvent, render, screen, within } from "@testing-library/react";
import type { ReactNode } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { AddToCollection } from "./AddToCollection";
import { CollectionView } from "./CollectionView";
import { Collections } from "./Collections";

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

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });

const wrap = (node: ReactNode) =>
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

describe("Collections", () => {
  it("lists the collections with the number of photos and when they changed", () => {
    wrap(
      <Collections
        items={collectionsFixture.items}
        now={collectionsFixture.now}
        covers={collectionsFixture.covers}
      />,
    );
    expect(screen.getByRole("heading", { name: "Collections" })).toBeTruthy();
    const card = screen.getByRole("link", { name: /Portfolio 2026/ });
    expect(card.getAttribute("href")).toBe("/collections/c1");
    expect(card.textContent).toContain("48 photos  ·  Updated 2 days ago");
    expect(screen.getAllByRole("listitem")).toHaveLength(5);
  });

  it("makes a collection and opens it", async () => {
    const calls = stub(() =>
      json({ ...collectionsFixture.items[0]!, id: "new", name: "Best" }, 201),
    );
    wrap(<Collections items={[]} />);
    expect(screen.getByText(/No collection yet/)).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "New collection" }));
    fireEvent.change(screen.getByLabelText("Name of the collection"), {
      target: { value: "Best" },
    });
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Create" }));
    });
    expect(calls).toEqual([{ url: "/v1/collections", method: "POST", body: { name: "Best" } }]);
    expect(push).toHaveBeenCalledWith("/collections/new");
  });

  it.each([
    [409, "A collection with this name exists already."],
    [422, "Give it a name of up to 100 characters."],
    [500, "That did not work. Try again."],
  ])("says why a collection was not made (%i)", async (status, text) => {
    stub(() => json({}, status));
    wrap(<Collections items={[]} />);
    fireEvent.click(screen.getByRole("button", { name: "New collection" }));
    fireEvent.change(screen.getByLabelText("Name of the collection"), {
      target: { value: "Best" },
    });
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Create" }));
    });
    expect(screen.getByRole("alert").textContent).toBe(text);
    expect(push).not.toHaveBeenCalled();
  });

  it("says so, and offers nothing, to a person who works on single shoots", () => {
    wrap(<Collections items={[]} unavailable />);
    expect(screen.getByText("Collections are for team members who see every shoot.")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "New collection" })).toBeNull();
  });
});

describe("CollectionView", () => {
  const show = (over: Partial<Parameters<typeof CollectionView>[0]> = {}) =>
    wrap(
      <CollectionView
        collection={collectionFixture.collection}
        photos={collectionFixture.photos}
        covers={collectionFixture.covers}
        {...over}
      />,
    );

  it("shows the photos with their shoots, and leads each to its file", () => {
    show();
    expect(screen.getByRole("heading", { name: "Portfolio 2026" })).toBeTruthy();
    expect(screen.getByText("48 photos from 9 shoots")).toBeTruthy();
    const link = screen.getByRole("link", { name: "IMG_0188.jpg, Skywalker wedding" });
    expect(link.getAttribute("href")).toBe("/shoots/s1/a/p2");
    expect(screen.getByRole("link", { name: "Download all" }).getAttribute("href")).toBe(
      "/v1/collections/c1/download",
    );
    expect(screen.getByRole("link", { name: "‹ Collections" }).getAttribute("href")).toBe(
      "/collections",
    );
  });

  it("takes a photo out of the collection and counts it", async () => {
    const calls = stub(() => new Response(null, { status: 204 }));
    show();
    await act(async () => {
      fireEvent.click(
        screen.getByRole("button", {
          name: "Remove IMG_0188.jpg, Skywalker wedding from the collection",
        }),
      );
    });
    expect(calls).toEqual([
      { url: "/v1/collections/c1/assets/p2", method: "DELETE", body: undefined },
    ]);
    expect(screen.queryByText("IMG_0188.jpg")).toBeNull();
    expect(screen.getByText("47 photos from 9 shoots")).toBeTruthy();
    expect(refresh).toHaveBeenCalled();
  });

  it("renames the collection", async () => {
    const calls = stub(() => json({ ...collectionFixture.collection, name: "Best of" }));
    show();
    fireEvent.click(screen.getByRole("button", { name: "Rename" }));
    fireEvent.change(screen.getByLabelText("Name of the collection"), {
      target: { value: "Best of" },
    });
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Save" }));
    });
    expect(calls).toEqual([
      { url: "/v1/collections/c1", method: "PATCH", body: { name: "Best of" } },
    ]);
    expect(screen.getByRole("heading", { name: "Best of" })).toBeTruthy();
  });

  it("says when the name is taken and keeps the old one", async () => {
    stub(() => json({}, 409));
    show();
    fireEvent.click(screen.getByRole("button", { name: "Rename" }));
    fireEvent.change(screen.getByLabelText("Name of the collection"), {
      target: { value: "Portraits" },
    });
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Save" }));
    });
    expect(screen.getByRole("alert").textContent).toBe(
      "A collection with this name exists already.",
    );
  });

  it("asks before it deletes the collection, then goes back to the list", async () => {
    const calls = stub(() => new Response(null, { status: 204 }));
    show();
    fireEvent.click(screen.getByRole("button", { name: "Delete collection" }));
    expect(calls).toEqual([]);
    expect(
      screen.getByText(/Delete Portfolio 2026\? The photos stay in their shoots\./),
    ).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Cancel" }));
    expect(screen.getByRole("button", { name: "Delete collection" })).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Delete collection" }));
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Delete" }));
    });
    expect(calls).toEqual([{ url: "/v1/collections/c1", method: "DELETE", body: undefined }]);
    expect(push).toHaveBeenCalledWith("/collections");
  });

  it("loads the next page", async () => {
    const calls = stub(() =>
      json({
        items: [{ ...collectionFixture.photos[0]!, assetId: "z9", filename: "IMG_9999.jpg" }],
      }),
    );
    show({ nextCursor: "abc" });
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Show more" }));
    });
    expect(calls[0]!.url).toBe("/v1/collections/c1/assets?cursor=abc");
    expect(screen.getByText("IMG_9999.jpg")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Show more" })).toBeNull();
  });

  it("says so when it is empty, and has nothing to download", () => {
    show({
      photos: [],
      collection: { ...collectionFixture.collection, photoCount: 0, shootCount: 0 },
    });
    expect(screen.getByText(/This collection is empty/)).toBeTruthy();
    expect(screen.getByText("No photos yet")).toBeTruthy();
    expect(screen.getByRole("link", { name: "Download all" }).getAttribute("aria-disabled")).toBe(
      "true",
    );
  });
});

describe("AddToCollection", () => {
  const tile = { left: 574, top: 340, right: 824, bottom: 530 };
  const onClose = vi.fn();
  const open = (preset?: { collections: typeof collectionsFixture.items; memberOf: string[] }) =>
    wrap(<AddToCollection assetIds={["a6"]} tile={tile} onClose={onClose} preset={preset} />);

  beforeEach(() => onClose.mockReset());

  it("lists the collections and checks the ones the photo is in", async () => {
    stub((c) =>
      c.url === "/v1/collections"
        ? json({ items: collectionsFixture.items })
        : json({ items: [{ id: "c1", name: "Portfolio 2026" }] }),
    );
    await act(async () => open());
    const mine = screen.getByRole("menuitemcheckbox", { name: /Portfolio 2026/ });
    expect(mine.getAttribute("aria-checked")).toBe("true");
    expect(
      screen
        .getByRole("menuitemcheckbox", { name: /Weddings, best of/ })
        .getAttribute("aria-checked"),
    ).toBe("false");
    expect(screen.getByRole("dialog", { name: "Add to collection" })).toBeTruthy();
  });

  it("adds the photo to a collection and takes it out again", async () => {
    const calls = stub(() => new Response("{}", { status: 200 }));
    open({ collections: collectionsFixture.items, memberOf: ["c1"] });
    await act(async () => {
      fireEvent.click(screen.getByRole("menuitemcheckbox", { name: /Weddings, best of/ }));
    });
    await act(async () => {
      fireEvent.click(screen.getByRole("menuitemcheckbox", { name: /Portfolio 2026/ }));
    });
    expect(calls).toEqual([
      { url: "/v1/collections/c2/assets", method: "POST", body: { assetIds: ["a6"] } },
      { url: "/v1/collections/c1/assets/a6", method: "DELETE", body: undefined },
    ]);
    expect(
      screen
        .getByRole("menuitemcheckbox", { name: /Weddings, best of/ })
        .getAttribute("aria-checked"),
    ).toBe("true");
    expect(
      screen.getByRole("menuitemcheckbox", { name: /Portfolio 2026/ }).getAttribute("aria-checked"),
    ).toBe("false");
  });

  it("adds several files at once and does not take them out again", async () => {
    const calls = stub((c) =>
      c.url === "/v1/collections" ? json({ items: collectionsFixture.items }) : json({ added: 3 }),
    );
    await act(async () => {
      wrap(<AddToCollection assetIds={["a3", "a6", "a7"]} tile={tile} onClose={onClose} />);
    });
    const weddings = screen.getByRole("menuitemcheckbox", { name: /Weddings, best of/ });
    await act(async () => {
      fireEvent.click(weddings);
    });
    await act(async () => {
      fireEvent.click(weddings);
    });
    // no membership of one file is asked for, and the second click does nothing
    expect(calls).toEqual([
      { url: "/v1/collections", method: "GET", body: undefined },
      { url: "/v1/collections/c2/assets", method: "POST", body: { assetIds: ["a3", "a6", "a7"] } },
    ]);
    expect(weddings.getAttribute("aria-checked")).toBe("true");
  });

  it("makes a collection and puts the photo in it", async () => {
    const calls = stub((c) =>
      c.url === "/v1/collections"
        ? json({ ...collectionsFixture.items[0]!, id: "new", name: "Fresh", photoCount: 0 }, 201)
        : json({ added: 1 }),
    );
    open({ collections: [], memberOf: [] });
    fireEvent.click(screen.getByRole("button", { name: /New collection/ }));
    fireEvent.change(screen.getByLabelText("Name of the collection"), {
      target: { value: "Fresh" },
    });
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Create" }));
    });
    expect(calls).toEqual([
      { url: "/v1/collections", method: "POST", body: { name: "Fresh" } },
      { url: "/v1/collections/new/assets", method: "POST", body: { assetIds: ["a6"] } },
    ]);
    expect(
      screen.getByRole("menuitemcheckbox", { name: /Fresh/ }).getAttribute("aria-checked"),
    ).toBe("true");
  });

  it("says when it did not work and leaves the check as it was", async () => {
    stub(() => new Response("{}", { status: 500 }));
    open({ collections: collectionsFixture.items, memberOf: [] });
    await act(async () => {
      fireEvent.click(screen.getByRole("menuitemcheckbox", { name: /Portraits/ }));
    });
    expect(within(screen.getByRole("dialog")).getByRole("alert").textContent).toBe(
      "That did not work. Try again.",
    );
    expect(
      screen.getByRole("menuitemcheckbox", { name: /Portraits/ }).getAttribute("aria-checked"),
    ).toBe("false");
  });

  it("closes on Escape and on a click outside", () => {
    open({ collections: collectionsFixture.items, memberOf: [] });
    fireEvent.keyDown(document, { key: "Escape" });
    expect(onClose).toHaveBeenCalledTimes(1);
    fireEvent.pointerDown(document.body);
    expect(onClose).toHaveBeenCalledTimes(2);
  });
});
