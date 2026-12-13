// SPDX-License-Identifier: AGPL-3.0-only

const safeMethods = new Set(["GET", "HEAD", "OPTIONS"]);

/** Headers that are passed on to the server. Everything else, the Host and the Origin included, is left out. */
const passed = [
  "cookie",
  "authorization",
  "content-type",
  "accept",
  "range",
  "if-none-match",
  "if-modified-since",
  "last-event-id",
  "x-share-session",
  "x-forwarded-for",
  "user-agent",
];

/** The cookie that holds a client's share session. Only the /g/v1 proxy turns it into `X-Share-Session`. */
export const GUEST_COOKIE = "sb_guest";

/** The cookie of a signed-in account. A client who is signed in opens share links as that account. */
export const ACCOUNT_COOKIE = "sb_session";

/** Reads one cookie from a Cookie header. */
export function cookieValue(header: string | null, name: string): string | undefined {
  if (!header) return undefined;
  for (const part of header.split(";")) {
    const i = part.indexOf("=");
    if (i > 0 && part.slice(0, i).trim() === name)
      return decodeURIComponent(part.slice(i + 1).trim());
  }
  return undefined;
}

/**
 * The headers for a request made on a client's share link: the guest session from its cookie, and no other cookie,
 * so a photographer who is signed in in the same browser still acts as the guest on the guest pages.
 */
export function guestHeaders(incoming: Headers): Headers {
  const out = forwardHeaders(incoming);
  out.delete("cookie");
  out.delete("authorization");
  const session = cookieValue(incoming.get("cookie"), GUEST_COOKIE);
  if (session) out.set("x-share-session", session);
  else out.delete("x-share-session");
  return out;
}

export function forwardHeaders(incoming: Headers): Headers {
  const out = new Headers();
  for (const name of passed) {
    const value = incoming.get(name);
    if (value) out.set(name, value);
  }
  return out;
}

/** A write must come from this site. A request without an Origin (a script, a tool) is not a browser form. */
export function sameOrigin(method: string, headers: Headers): boolean {
  if (safeMethods.has(method.toUpperCase())) return true;
  const origin = headers.get("origin");
  if (!origin) return true;
  try {
    return new URL(origin).host === headers.get("host");
  } catch {
    return false;
  }
}

/** The server builds links with its own address. In the browser they must stay on this site. */
export function rewriteLocation(location: string, apiBase: string): string {
  try {
    const target = new URL(location, apiBase);
    const base = new URL(apiBase);
    if (target.origin === base.origin) return `${target.pathname}${target.search}`;
  } catch {
    // not an address: leave it
  }
  return location;
}
