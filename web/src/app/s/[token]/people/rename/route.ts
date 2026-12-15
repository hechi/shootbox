// SPDX-License-Identifier: AGPL-3.0-only
import { apiBase } from "@/api/server";
import type { ShareGuest } from "@/api/types";
import { addPerson } from "@/lib/guests";
import { guestCookies, withCookies } from "@/lib/guestRoutes";
import { forwardHeaders, sameOrigin } from "@/lib/proxy";
import type { NextRequest } from "next/server";

export const dynamic = "force-dynamic";

/** Screen 40: the person in use gets another name, on the server and in the list of this browser. */
export async function POST(req: NextRequest, context: { params: Promise<{ token: string }> }) {
  if (!sameOrigin(req.method, req.headers)) {
    return Response.json({ status: 403, code: "auth.cross_origin" }, { status: 403 });
  }
  const { token } = await context.params;
  const { current, people } = guestCookies(req);
  if (!current)
    return Response.json({ status: 401, code: "share.session_invalid" }, { status: 401 });
  const headers = forwardHeaders(req.headers);
  headers.delete("cookie");
  headers.delete("authorization");
  headers.set("x-share-session", current);
  headers.set("content-type", "application/json");
  let res: Response;
  try {
    res = await fetch(`${apiBase()}/v1/share/${encodeURIComponent(token)}/me`, {
      method: "PATCH",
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
  const guest = (await res.json()) as ShareGuest;
  return withCookies(
    Response.json({ displayName: guest.displayName }),
    req,
    addPerson(people, token, { token: current, name: guest.displayName }),
  );
}
