// SPDX-License-Identifier: AGPL-3.0-only

/**
 * The people who joined share links in this browser (screens 39 to 41), kept in one HttpOnly cookie so that scripts
 * never see their session tokens. For each link: the sessions in the order they joined, each with its name.
 */
export type Person = { token: string; name: string };
export type People = Record<string, Person[]>;

/** The cookie with the people of every link. `sb_guest` stays the session in use. */
export const PEOPLE_COOKIE = "sb_people";

/** At most this many people per link; a new one pushes out the one who joined first. */
export const MAX_PER_LINK = 5;
/** A cookie must stay under about 4 KB; links used longest ago go first. */
const MAX_BYTES = 3800;

/** Reads the cookie. Anything broken counts as nobody. */
export function parsePeople(raw: string | undefined | null): People {
  if (!raw) return {};
  try {
    const data = JSON.parse(raw) as unknown;
    if (!data || typeof data !== "object" || Array.isArray(data)) return {};
    const out: People = {};
    for (const [link, list] of Object.entries(data as Record<string, unknown>)) {
      if (!Array.isArray(list)) continue;
      const people = list.flatMap((p) =>
        Array.isArray(p) && typeof p[0] === "string" && typeof p[1] === "string"
          ? [{ token: p[0], name: p[1] }]
          : [],
      );
      if (people.length > 0) out[link] = people.slice(-MAX_PER_LINK);
    }
    return out;
  } catch {
    return {};
  }
}

/** The cookie's value. Links are kept in the order they were last used, so the oldest are dropped to fit. */
export function serializePeople(people: People): string {
  const entries = Object.entries(people).filter(([, list]) => list.length > 0);
  const encode = (list: [string, Person[]][]) =>
    JSON.stringify(
      Object.fromEntries(list.map(([l, ps]) => [l, ps.map((p) => [p.token, p.name])])),
    );
  let value = encode(entries);
  while (entries.length > 1 && encodeURIComponent(value).length > MAX_BYTES) {
    entries.shift();
    value = encode(entries);
  }
  return value;
}

/** Puts a link last, as the one used most recently. */
function touched(people: People, link: string, list: Person[]): People {
  const rest = Object.fromEntries(Object.entries(people).filter(([l]) => l !== link));
  return list.length > 0 ? { ...rest, [link]: list } : rest;
}

/** Someone joined the link, or their session is known again: they are on the list, once. */
export function addPerson(people: People, link: string, person: Person): People {
  const list = (people[link] ?? []).filter((p) => p.token !== person.token);
  return touched(people, link, [...list, person].slice(-MAX_PER_LINK));
}

/** This browser forgets a person of the link. */
export function removePerson(people: People, link: string, token: string): People {
  return touched(
    people,
    link,
    (people[link] ?? []).filter((p) => p.token !== token),
  );
}

export function renamePerson(people: People, link: string, token: string, name: string): People {
  return touched(
    people,
    link,
    (people[link] ?? []).map((p) => (p.token === token ? { ...p, name } : p)),
  );
}

/** The people of a link, with the session in use added when the list does not know it yet. */
export function peopleOf(
  people: People,
  link: string,
  current?: { token: string; name: string },
): Person[] {
  const list = people[link] ?? [];
  if (!current || list.some((p) => p.token === current.token)) return list;
  return [...list, current];
}

/** A Set-Cookie value for an HttpOnly cookie of the whole site; no value deletes it. */
export function cookieHeader(
  name: string,
  value: string | null,
  secure: boolean,
  maxAgeDays = 30,
): string {
  const parts =
    value === null
      ? [`${name}=`, "Max-Age=0"]
      : [`${name}=${encodeURIComponent(value)}`, `Max-Age=${maxAgeDays * 86400}`];
  return [...parts, "Path=/", "HttpOnly", "SameSite=Lax", ...(secure ? ["Secure"] : [])].join("; ");
}
