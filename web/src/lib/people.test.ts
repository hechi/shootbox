// SPDX-License-Identifier: AGPL-3.0-only
import { describe, expect, it } from "vitest";
import { avatarColor, formatDay, inviteErrorKey, inviteUrl, putMember, roleCell } from "./people";

describe("inviteUrl", () => {
  it("puts the invitation on this site, whatever address the server names", () => {
    expect(inviteUrl("http://127.0.0.1:8080/invite/abc_DEF-123", "https://pics.example.com")).toBe(
      "https://pics.example.com/invite/abc_DEF-123",
    );
    expect(inviteUrl("not an address", "https://pics.example.com")).toBe("not an address");
  });
});

describe("formatDay", () => {
  it("writes a day as the screens do, and nothing for nothing", () => {
    expect(formatDay("2027-01-30T23:59:59Z")).toBe("30 Jan 2027");
    expect(formatDay(undefined)).toBe("");
    expect(formatDay("nope")).toBe("");
  });
});

describe("roleCell", () => {
  it("lets the team's role be, and offers the others a change or the way out", () => {
    expect(roleCell({ kind: "team" })).toEqual({ kind: "text" });
    expect(roleCell({ kind: "member" })).toEqual({
      kind: "select",
      roles: ["collaborator", "client"],
      remove: "remove",
    });
    expect(roleCell({ kind: "invited" })).toEqual({
      kind: "select",
      roles: ["collaborator", "client"],
      remove: "withdraw",
    });
    expect(roleCell({ kind: "guest" })).toEqual({ kind: "select", roles: [], remove: "remove" });
  });
});

describe("inviteErrorKey", () => {
  it("has a text for each refusal the server makes, and one for the rest", () => {
    expect(inviteErrorKey("member.is_team")).toBe("people.error.member.is_team");
    expect(inviteErrorKey("member.email.invalid")).toBe("people.error.member.email.invalid");
    expect(inviteErrorKey("anything")).toBe("people.error.generic");
    expect(inviteErrorKey(undefined)).toBe("people.error.generic");
  });
});

describe("putMember", () => {
  const a = { id: "a", kind: "member", role: "client", displayName: "A" } as const;
  it("adds a person, or replaces the one with that id", () => {
    expect(putMember([a], { ...a, id: "b" }).map((m) => m.id)).toEqual(["a", "b"]);
    expect(putMember([a], { ...a, role: "collaborator" })).toEqual([
      { ...a, role: "collaborator" },
    ]);
  });
});

describe("avatarColor", () => {
  it("goes round the colors", () => {
    expect(avatarColor(0)).toBe("var(--accent)");
    expect(avatarColor(5)).toBe(avatarColor(0));
  });
});
