// SPDX-License-Identifier: AGPL-3.0-only
import { addPerson, removePerson, type People } from "@/lib/guests";
import { guestCookies, guestOfSession, withCookies } from "@/lib/guestRoutes";
import { sameOrigin } from "@/lib/proxy";
import type { NextRequest } from "next/server";

export const dynamic = "force-dynamic";

/**
 * Screen 39: another person of this link who joined in this browser goes on, with their own marks. Without `index`
 * the first person whose session is still good is taken, for a browser that comes back from another link. Sessions
 * that ended on the server are forgotten on the way.
 */
export async function POST(req: NextRequest, context: { params: Promise<{ token: string }> }) {
  if (!sameOrigin(req.method, req.headers)) {
    return Response.json({ status: 403, code: "auth.cross_origin" }, { status: 403 });
  }
  const { token } = await context.params;
  const body = (await req.json().catch(() => ({}))) as { index?: unknown };
  const cookies = guestCookies(req);
  const current = cookies.current;
  let people: People = cookies.people;
  // the person in use stays on the list when somebody else takes over
  if (current) {
    const me = await guestOfSession(req, token, current);
    if (me && !me.hasAccount)
      people = addPerson(people, token, { token: current, name: me.displayName });
  }
  const list = people[token] ?? [];
  const wanted = typeof body.index === "number" ? [list[body.index]] : list;
  for (const person of wanted) {
    if (!person) continue;
    const guest = await guestOfSession(req, token, person.token);
    if (guest) {
      people = addPerson(people, token, { token: person.token, name: guest.displayName });
      return withCookies(
        Response.json({ displayName: guest.displayName }),
        req,
        people,
        person.token,
      );
    }
    people = removePerson(people, token, person.token);
  }
  return withCookies(
    Response.json({ status: 410, code: "share.session_gone" }, { status: 410 }),
    req,
    people,
    current,
  );
}
