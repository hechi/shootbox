// SPDX-License-Identifier: AGPL-3.0-only
import { removePerson } from "@/lib/guests";
import { guestCookies, guestOfSession, withCookies } from "@/lib/guestRoutes";
import { sameOrigin } from "@/lib/proxy";
import type { NextRequest } from "next/server";

export const dynamic = "force-dynamic";

/**
 * Screen 41: this browser forgets the person in use. Their session stays good on the server, so their marks still
 * count; the next person of the link who is still good takes over, or nobody (the name page comes).
 */
export async function POST(req: NextRequest, context: { params: Promise<{ token: string }> }) {
  if (!sameOrigin(req.method, req.headers)) {
    return Response.json({ status: 403, code: "auth.cross_origin" }, { status: 403 });
  }
  const { token } = await context.params;
  const { current, people: before } = guestCookies(req);
  let people = current ? removePerson(before, token, current) : before;
  for (const person of people[token] ?? []) {
    if (await guestOfSession(req, token, person.token)) {
      return withCookies(Response.json({ next: true }), req, people, person.token);
    }
    people = removePerson(people, token, person.token);
  }
  return withCookies(Response.json({ next: false }), req, people, null);
}
