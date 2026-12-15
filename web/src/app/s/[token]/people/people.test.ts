// SPDX-License-Identifier: AGPL-3.0-only
import { parsePeople, serializePeople, type People } from "@/lib/guests";
import { NextRequest } from "next/server";
import { afterEach, describe, expect, it, vi } from "vitest";
import { POST as join } from "../session/route";
import { POST as leave } from "./leave/route";
import { POST as rename } from "./rename/route";
import { POST as switchTo } from "./switch/route";

const link = "link-token-0123456789";
const context = { params: Promise.resolve({ token: link }) };

/** The server: which sessions are good on the link, and their names. */
function server(good: Record<string, string>) {
  const calls: { url: string; method: string; session?: string; body?: string }[] = [];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string, init?: RequestInit) => {
      const headers = new Headers(init?.headers);
      const session = headers.get("x-share-session") ?? undefined;
      const method = init?.method ?? "GET";
      calls.push({ url, method, session, body: init?.body ? String(init.body) : undefined });
      if (url.endsWith("/session")) {
        return Response.json({
          sessionToken: "t-new",
          displayName: "Rey P.",
          expiresAt: "2027-01-01T00:00:00Z",
        });
      }
      if (!session || !(session in good))
        return Response.json({ code: "share.session_invalid" }, { status: 401 });
      const name = method === "PATCH" ? JSON.parse(String(init!.body)).displayName : good[session];
      return Response.json({ displayName: name, hasAccount: false });
    }),
  );
  return calls;
}

function request(path: string, cookies: { current?: string; people?: People }, body: unknown = {}) {
  const jar = [
    cookies.current ? `sb_guest=${cookies.current}` : null,
    cookies.people ? `sb_people=${encodeURIComponent(serializePeople(cookies.people))}` : null,
  ].filter(Boolean);
  return new NextRequest(`http://localhost/s/${link}/${path}`, {
    method: "POST",
    headers: { cookie: jar.join("; "), "content-type": "application/json" },
    body: JSON.stringify(body),
  });
}

/** What the response sets: the session in use (null when ended) and the people. */
function cookiesOf(res: Response) {
  const out: { current?: string | null; people?: People } = {};
  for (const line of res.headers.getSetCookie()) {
    const [pair] = line.split(";");
    const [name, ...rest] = pair!.split("=");
    const value = decodeURIComponent(rest.join("="));
    if (name === "sb_guest") out.current = line.includes("Max-Age=0") ? null : value;
    if (name === "sb_people") out.people = line.includes("Max-Age=0") ? {} : parsePeople(value);
  }
  return out;
}

const leia = { token: "t-leia", name: "Leia O." };
const luke = { token: "t-luke", name: "Luke S." };

afterEach(() => vi.unstubAllGlobals());

describe("the people of a share link", () => {
  it("joining remembers the new person next to those before", async () => {
    server({});
    const res = await join(
      request("session", { people: { [link]: [leia] } }, { displayName: "Rey P." }),
      context,
    );
    expect(res.status).toBe(200);
    const set = cookiesOf(res);
    expect(set.current).toBe("t-new");
    expect(set.people![link]).toEqual([leia, { token: "t-new", name: "Rey P." }]);
  });

  it("switching keeps the person in use on the list and makes the other one current", async () => {
    server({ "t-leia": "Leia O.", "t-luke": "Luke S." });
    const res = await switchTo(
      request("people/switch", { current: "t-leia", people: { [link]: [luke] } }, { index: 0 }),
      context,
    );
    expect(res.status).toBe(200);
    const set = cookiesOf(res);
    expect(set.current).toBe("t-luke");
    expect(set.people![link]).toEqual([leia, luke]);
  });

  it("without an index the first good session takes over and ended ones are forgotten", async () => {
    server({ "t-luke": "Luke S." });
    const res = await switchTo(
      request("people/switch", { people: { [link]: [leia, luke] } }),
      context,
    );
    const set = cookiesOf(res);
    expect(set.current).toBe("t-luke");
    expect(set.people![link]).toEqual([luke]);
  });

  it("says so when nobody of the link is left", async () => {
    server({});
    const res = await switchTo(request("people/switch", { people: { [link]: [leia] } }), context);
    expect(res.status).toBe(410);
    expect(cookiesOf(res).people).toEqual({});
  });

  it("leaving forgets the person in this browser only, and the next one goes on", async () => {
    const calls = server({ "t-leia": "Leia O.", "t-luke": "Luke S." });
    let res = await leave(
      request("people/leave", { current: "t-leia", people: { [link]: [leia, luke] } }),
      context,
    );
    expect(await res.json()).toEqual({ next: true });
    let set = cookiesOf(res);
    expect(set.current).toBe("t-luke");
    expect(set.people![link]).toEqual([luke]);
    // nothing is deleted on the server
    expect(calls.every((c) => c.method === "GET")).toBe(true);

    res = await leave(
      request("people/leave", { current: "t-luke", people: { [link]: [luke] } }),
      context,
    );
    expect(await res.json()).toEqual({ next: false });
    set = cookiesOf(res);
    expect(set.current).toBeNull();
    expect(set.people).toEqual({});
  });

  it("renaming asks the server with the session in use and updates the list", async () => {
    const calls = server({ "t-leia": "Leia O." });
    const res = await rename(
      request(
        "people/rename",
        { current: "t-leia", people: { [link]: [leia] } },
        { displayName: "Leia Organa" },
      ),
      context,
    );
    expect(res.status).toBe(200);
    expect(calls).toEqual([
      expect.objectContaining({
        method: "PATCH",
        session: "t-leia",
        body: '{"displayName":"Leia Organa"}',
      }),
    ]);
    expect(cookiesOf(res).people![link]).toEqual([{ token: "t-leia", name: "Leia Organa" }]);
  });

  it("refuses a request from another site", async () => {
    server({});
    const req = new NextRequest(`http://localhost/s/${link}/people/leave`, {
      method: "POST",
      headers: { origin: "https://evil.example", host: "localhost" },
    });
    expect((await leave(req, context)).status).toBe(403);
  });
});
