// SPDX-License-Identifier: AGPL-3.0-only
import { apiBase } from "@/api/server";
import { addPerson, cookieHeader, parsePeople, PEOPLE_COOKIE, serializePeople } from "@/lib/guests";
import { ACCOUNT_COOKIE, GUEST_COOKIE, cookieValue, forwardHeaders, sameOrigin } from "@/lib/proxy";
import type { NextRequest } from "next/server";

export const dynamic = "force-dynamic";

type ShareSession = { sessionToken: string; displayName: string; expiresAt: string };

/**
 * Opens a client's session on a share link. The session token goes into an HttpOnly cookie, so scripts on the page
 * never see it, and the browser sends it with pictures and live updates too.
 */
export async function POST(req: NextRequest, context: { params: Promise<{ token: string }> }) {
  if (!sameOrigin(req.method, req.headers)) {
    return Response.json({ status: 403, code: "auth.cross_origin" }, { status: 403 });
  }
  const { token } = await context.params;
  const people = parsePeople(cookieValue(req.headers.get("cookie"), PEOPLE_COOKIE));
  const headers = forwardHeaders(req.headers);
  // only the account's cookie goes on: a client who is signed in gets a session that is their account
  const account = cookieValue(req.headers.get("cookie"), ACCOUNT_COOKIE);
  headers.delete("cookie");
  if (account) headers.set("cookie", `${ACCOUNT_COOKIE}=${account}`);
  headers.delete("x-share-session");
  headers.set("content-type", "application/json");
  let res: Response;
  try {
    res = await fetch(`${apiBase()}/v1/share/${encodeURIComponent(token)}/session`, {
      method: "POST",
      headers,
      body: await req.text(),
      cache: "no-store",
    });
  } catch {
    return Response.json({ status: 502, code: "server.unreachable" }, { status: 502 });
  }
  if (!res.ok) {
    return new Response(res.body, {
      status: res.status,
      headers: { "content-type": res.headers.get("content-type") ?? "application/problem+json" },
    });
  }
  const session = (await res.json()) as ShareSession;
  const out = Response.json(
    { displayName: session.displayName },
    { headers: { "cache-control": "no-store" } },
  );
  const secure =
    req.nextUrl.protocol === "https:" || req.headers.get("x-forwarded-proto") === "https";
  const expires = new Date(session.expiresAt).toUTCString();
  out.headers.append(
    "set-cookie",
    `${GUEST_COOKIE}=${encodeURIComponent(session.sessionToken)}; Path=/; HttpOnly; SameSite=Lax; Expires=${expires}${secure ? "; Secure" : ""}`,
  );
  // the browser remembers who joined, so they can switch back later (screen 39); an account is not a person here
  if (!account) {
    out.headers.append(
      "set-cookie",
      cookieHeader(
        PEOPLE_COOKIE,
        serializePeople(
          addPerson(people, token, { token: session.sessionToken, name: session.displayName }),
        ),
        secure,
      ),
    );
  }
  return out;
}
