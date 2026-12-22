// SPDX-License-Identifier: AGPL-3.0-only
import type { Asset, AssetPage } from "@/api/types";
import { describe, expect, it } from "vitest";
import { neighbours, type Fetcher } from "./lightboxData";

const file = (n: number): Asset => ({
  id: `a${n}`,
  shootId: "s",
  kind: "photo",
  filename: `IMG_${n}.jpg`,
  state: "ready",
  createdAt: "2026-12-12T10:00:00Z",
});

/** The server: `count` files in pages of `size`. */
function server(count: number, size: number): Fetcher {
  const all = Array.from({ length: count }, (_, i) => file(i + 1));
  return async <T>(path: string) => {
    const cursor = new URL(path, "http://x").searchParams.get("cursor");
    const from = cursor ? Number(cursor) : 0;
    const items = all.slice(from, from + size);
    const next = from + size < count ? String(from + size) : undefined;
    return { items, nextCursor: next, counts: { all: count } } as unknown as T & AssetPage;
  };
}

const find = (get: Fetcher, id: string) =>
  neighbours(get, "s", "sort=name&limit=200", { kind: "all" }, id);

describe("neighbours", () => {
  it("knows the files before and after, and nothing to start again from in the middle", async () => {
    const n = await find(server(5, 200), "a3");
    expect(n).toMatchObject({ index: 2, total: 5, wrapTo: null });
    expect(n?.previous?.id).toBe("a2");
    expect(n?.next?.id).toBe("a4");
  });

  it("starts again from the first file after the last one", async () => {
    const n = await find(server(5, 200), "a5");
    expect(n?.next).toBeNull();
    expect(n?.wrapTo?.id).toBe("a1");
    expect(n?.previous?.id).toBe("a4");
  });

  it("finds the first file when the last is on a later page", async () => {
    const n = await find(server(7, 3), "a7");
    expect(n?.index).toBe(6);
    expect(n?.wrapTo?.id).toBe("a1");
    // the last file of a page still gets its real next file, not the first
    const mid = await find(server(7, 3), "a3");
    expect(mid?.next?.id).toBe("a4");
    expect(mid?.wrapTo).toBeNull();
  });

  it("has nothing to go on to when the gallery has one file, and none for the first of several", async () => {
    expect((await find(server(1, 200), "a1"))?.wrapTo).toBeNull();
    const first = await find(server(4, 200), "a1");
    expect(first?.wrapTo).toBeNull();
    expect(first?.previous).toBeNull();
  });

  it("finds nothing for a file the list does not have", async () => {
    expect(await find(server(3, 200), "zz")).toBeNull();
  });
});
