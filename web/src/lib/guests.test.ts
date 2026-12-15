// SPDX-License-Identifier: AGPL-3.0-only
import { describe, expect, it } from "vitest";
import {
  addPerson,
  cookieHeader,
  MAX_PER_LINK,
  parsePeople,
  peopleOf,
  removePerson,
  renamePerson,
  serializePeople,
} from "./guests";

const leia = { token: "t-leia", name: "Leia O." };
const luke = { token: "t-luke", name: "Luke S." };

describe("the people of share links in this browser", () => {
  it("reads what it wrote, and nothing from a broken cookie", () => {
    const people = addPerson(addPerson({}, "link-a", leia), "link-a", luke);
    expect(parsePeople(serializePeople(people))).toEqual({ "link-a": [leia, luke] });
    for (const bad of [undefined, "", "nope", "[]", '{"a":"x"}', '{"a":[[1,2]]}']) {
      expect(parsePeople(bad)).toEqual({});
    }
  });

  it("keeps each person once, at most five per link, the first who joined going first", () => {
    let people = addPerson({}, "l", leia);
    people = addPerson(people, "l", leia);
    expect(people.l).toEqual([leia]);
    for (let i = 0; i < 6; i++) people = addPerson(people, "l", { token: `t${i}`, name: `P${i}` });
    expect(people.l).toHaveLength(MAX_PER_LINK);
    expect(people.l!.map((p) => p.name)).toEqual(["P1", "P2", "P3", "P4", "P5"]);
  });

  it("renames and forgets one person, and a link without people goes", () => {
    let people = addPerson(addPerson({}, "l", leia), "l", luke);
    people = renamePerson(people, "l", "t-leia", "Leia Organa");
    expect(people.l!.map((p) => p.name)).toEqual(["Leia Organa", "Luke S."]);
    people = removePerson(people, "l", "t-leia");
    expect(people.l).toEqual([luke]);
    expect(removePerson(people, "l", "t-luke")).toEqual({});
  });

  it("adds the session in use when the list does not know it yet", () => {
    expect(peopleOf({ l: [leia] }, "l", luke)).toEqual([leia, luke]);
    expect(peopleOf({ l: [leia] }, "l", leia)).toEqual([leia]);
    expect(peopleOf({}, "other")).toEqual([]);
  });

  it("drops the links used longest ago to stay under the cookie size", () => {
    let people = {};
    const long = "x".repeat(70);
    for (let l = 0; l < 20; l++) {
      for (let p = 0; p < 5; p++) {
        people = addPerson(people, `link-${l}-${long}`, { token: `${l}-${p}-${long}`, name: long });
      }
    }
    const value = serializePeople(people);
    expect(encodeURIComponent(value).length).toBeLessThanOrEqual(3800);
    const kept = Object.keys(parsePeople(value));
    // the newest link is kept, the oldest are not
    expect(kept).toContain(`link-19-${long}`);
    expect(kept).not.toContain(`link-0-${long}`);
  });

  it("writes HttpOnly cookies of the whole site, and deletes them", () => {
    expect(cookieHeader("sb_people", "{}", true)).toBe(
      "sb_people=%7B%7D; Max-Age=2592000; Path=/; HttpOnly; SameSite=Lax; Secure",
    );
    expect(cookieHeader("sb_guest", null, false)).toBe(
      "sb_guest=; Max-Age=0; Path=/; HttpOnly; SameSite=Lax",
    );
  });
});
