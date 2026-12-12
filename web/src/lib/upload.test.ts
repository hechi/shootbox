// SPDX-License-Identifier: AGPL-3.0-only
import { describe, expect, it, vi } from "vitest";
import { contentTypeOf, filesOf, runPool, uploadFile, UploadError, type Entry } from "./upload";

const file = (name: string, size: number, type = "") =>
  new File([new Uint8Array(size)], name, { type });
const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

describe("uploadFile", () => {
  const calls: [string, RequestInit | undefined][] = [];
  const server = (partStatuses: number[] = []) => {
    calls.length = 0;
    const queue = [...partStatuses];
    return vi.fn(async (url: string, init?: RequestInit) => {
      calls.push([url, init]);
      if (url.endsWith("/assets")) return json({ id: "u1", partSize: 4 }, 201);
      if (url.includes("/parts/")) return json({ code: "x" }, queue.shift() ?? 200);
      return json({ id: "a1" }, 202);
    }) as unknown as typeof fetch;
  };

  it("starts, sends the parts in order and completes", async () => {
    const progress: number[] = [];
    await uploadFile("s1", file("IMG.jpg", 10, "image/jpeg"), {
      fetch: server(),
      onProgress: (n) => progress.push(n),
    });
    expect(calls.map((c) => c[0])).toEqual([
      "/v1/shoots/s1/assets",
      "/v1/uploads/u1/parts/1",
      "/v1/uploads/u1/parts/2",
      "/v1/uploads/u1/parts/3",
      "/v1/uploads/u1/complete",
    ]);
    expect(JSON.parse(String(calls[0]?.[1]?.body))).toEqual({
      filename: "IMG.jpg",
      size: 10,
      contentType: "image/jpeg",
    });
    expect(progress).toEqual([4, 8, 10, 10]);
  });

  it("tries a part again when the connection or the server fails, but not forever", async () => {
    const sleeps: number[] = [];
    const sleep = async (ms: number) => void sleeps.push(ms);
    await uploadFile("s1", file("a.jpg", 4), { fetch: server([503, 502]), sleep });
    expect(sleeps).toEqual([600, 1200]);
    expect(calls.filter((c) => c[0].includes("/parts/"))).toHaveLength(3);

    const err = await uploadFile("s1", file("a.jpg", 4), {
      fetch: server([503, 503, 503, 503]),
      sleep,
    }).catch((e) => e);
    expect(err).toBeInstanceOf(UploadError);
    expect(err.retry).toBe(true);
  });

  it("does not try again what the server refused", async () => {
    const err = await uploadFile("s1", file("a.jpg", 4), {
      fetch: server([413]),
      sleep: async () => {},
    }).catch((e) => e);
    expect(err).toMatchObject({ code: "x", retry: false });
    expect(calls.filter((c) => c[0].includes("/parts/"))).toHaveLength(1);
  });

  it("reports a file the server does not take", async () => {
    const fetch = vi.fn(async () =>
      json({ code: "upload.type_unsupported" }, 415),
    ) as unknown as typeof globalThis.fetch;
    const err = await uploadFile("s1", file("a.exe", 4), { fetch }).catch((e) => e);
    expect(err).toMatchObject({ code: "upload.type_unsupported", retry: false });
  });

  it("names RAW files by the plain binary type", () => {
    expect(contentTypeOf(file("a.CR3", 1))).toBe("application/octet-stream");
    expect(contentTypeOf(file("a.jpg", 1, "image/jpeg"))).toBe("image/jpeg");
  });
});

describe("runPool", () => {
  it("runs at most `limit` at a time and all of them", async () => {
    let active = 0;
    let most = 0;
    const done: number[] = [];
    await runPool([1, 2, 3, 4, 5, 6, 7], 3, async (n) => {
      active++;
      most = Math.max(most, active);
      await new Promise((r) => setTimeout(r, 2));
      active--;
      done.push(n);
    });
    expect(most).toBe(3);
    expect(done.sort()).toEqual([1, 2, 3, 4, 5, 6, 7]);
  });
  it("is fine with nothing to do", async () => {
    await runPool([], 3, async () => {});
  });
});

describe("filesOf", () => {
  const fileEntry = (name: string, size = 1): Entry => ({
    isFile: true,
    isDirectory: false,
    name,
    file: (ok) => ok(file(name, size)),
  });
  const dirEntry = (name: string, children: Entry[], batch = 2): Entry => {
    return {
      isFile: false,
      isDirectory: true,
      name,
      createReader() {
        let at = 0;
        return {
          readEntries(ok) {
            const next = children.slice(at, at + batch);
            at += batch;
            ok(next);
          },
        };
      },
    };
  };

  it("reads folders to the end, in batches, and leaves hidden files out", async () => {
    const tree = dirEntry("shoot", [
      fileEntry("a.jpg"),
      fileEntry(".DS_Store"),
      dirEntry("raw", [fileEntry("b.CR3"), fileEntry("c.CR3"), fileEntry("d.CR3")]),
      fileEntry("e.jpg"),
      dirEntry(".hidden", [fileEntry("x.jpg")]),
    ]);
    expect((await filesOf(tree)).map((f) => f.name)).toEqual([
      "a.jpg",
      "b.CR3",
      "c.CR3",
      "d.CR3",
      "e.jpg",
    ]);
  });
});
