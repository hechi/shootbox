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
