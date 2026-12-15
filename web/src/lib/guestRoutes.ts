// SPDX-License-Identifier: AGPL-3.0-only
import { apiBase } from "@/api/server";
import type { ShareGuest } from "@/api/types";
import { cookieHeader, parsePeople, PEOPLE_COOKIE, serializePeople, type People } from "./guests";
import { GUEST_COOKIE, cookieValue, forwardHeaders } from "./proxy";

/** What the people routes of a share link read from the request. */
export function guestCookies(req: Request): { current?: string; people: People } {
  const header = req.headers.get("cookie");
  return {
    current: cookieValue(header, GUEST_COOKIE),
    people: parsePeople(cookieValue(header, PEOPLE_COOKIE)),
  };
}

export function isSecure(req: Request): boolean {
  return new URL(req.url).protocol === "https:" || req.headers.get("x-forwarded-proto") === "https";
}

/** The guest a session is on this link, or null when it is not good (any more) on it. */
export async function guestOfSession(
  req: Request,
  link: string,
  session: string,
): Promise<ShareGuest | null> {
  const headers = forwardHeaders(req.headers);
  headers.delete("cookie");
  headers.delete("authorization");
  headers.set("x-share-session", session);
  const res = await fetch(`${apiBase()}/v1/share/${encodeURIComponent(link)}/me`, {
    headers,
    cache: "no-store",
  }).catch(() => null);
  if (!res?.ok) return null;
  return (await res.json()) as ShareGuest;
}

/** The cookies after a change: the session in use (null ends it in this browser) and the people. */
export function withCookies(
  res: Response,
  req: Request,
  people: People,
  current?: string | null,
): Response {
  const secure = isSecure(req);
  if (current !== undefined)
    res.headers.append("set-cookie", cookieHeader(GUEST_COOKIE, current, secure));
  const value = serializePeople(people);
  res.headers.append(
    "set-cookie",
    cookieHeader(PEOPLE_COOKIE, value === "{}" ? null : value, secure),
  );
  return res;
}
