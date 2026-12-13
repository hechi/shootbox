// SPDX-License-Identifier: AGPL-3.0-only
import type { TeamMember } from "@/api/types";
import { describe, expect, it } from "vitest";
import { inviteRoles, joinUrl, mayGrant, putTeamMember, rowAccess, teamErrorKey } from "./team";

const row = (over: Partial<TeamMember> = {}): TeamMember => ({
  id: "u",
  displayName: "Rey P.",
  email: "rey@rebels.example",
  role: "collaborator",
  status: "active",
  isYou: false,
  ...over,
});

describe("mayGrant", () => {
  it("lets an owner give admin and collaborator, an admin collaborator, and nobody owner", () => {
    expect(mayGrant("owner", "admin")).toBe(true);
    expect(mayGrant("owner", "collaborator")).toBe(true);
    expect(mayGrant("owner", "owner")).toBe(false);
    expect(mayGrant("admin", "collaborator")).toBe(true);
    expect(mayGrant("admin", "admin")).toBe(false);
    expect(mayGrant("collaborator", "collaborator")).toBe(false);
    expect(mayGrant(undefined, "collaborator")).toBe(false);
  });
});

describe("inviteRoles", () => {
  it("offers what the person may give, collaborator first", () => {
    expect(inviteRoles("owner")).toEqual(["collaborator", "admin"]);
    expect(inviteRoles("admin")).toEqual(["collaborator"]);
    expect(inviteRoles("collaborator")).toEqual([]);
  });
});

describe("rowAccess", () => {
  it("lets an owner change a collaborator and an admin, not an owner and not themselves", () => {
    expect(rowAccess("owner", row())).toEqual({ role: true, toggle: true, withdraw: false });
    expect(rowAccess("owner", row({ role: "admin" }))).toEqual({
      role: true,
      toggle: true,
      withdraw: false,
    });
    expect(rowAccess("owner", row({ role: "owner" }))).toEqual({
      role: false,
      toggle: false,
      withdraw: false,
    });
    expect(rowAccess("owner", row({ isYou: true }))).toEqual({
      role: false,
      toggle: false,
      withdraw: false,
    });
  });
  it("lets an admin work on collaborators only", () => {
    expect(rowAccess("admin", row()).toggle).toBe(true);
    expect(rowAccess("admin", row({ role: "admin" })).toggle).toBe(false);
  });
  it("gives a waiting invitation a way back and no role", () => {
    expect(rowAccess("owner", row({ status: "invited" }))).toEqual({
      role: false,
      toggle: false,
      withdraw: true,
    });
    expect(rowAccess("admin", row({ status: "invited", role: "admin" })).withdraw).toBe(false);
  });
  it("lets a collaborator do nothing", () => {
    expect(rowAccess("collaborator", row())).toEqual({
      role: false,
      toggle: false,
      withdraw: false,
    });
  });
  it("lets a disabled person be enabled", () => {
    expect(rowAccess("owner", row({ status: "disabled" })).toggle).toBe(true);
  });
});

describe("teamErrorKey", () => {
  it("has a text for the refusals the server makes", () => {
    expect(teamErrorKey(409, "team.email_taken")).toBe("team.error.team.email_taken");
    expect(teamErrorKey(422, "team.email.invalid")).toBe("team.error.team.email.invalid");
    expect(teamErrorKey(403, undefined)).toBe("team.error.forbidden");
    expect(teamErrorKey(500, "x")).toBe("team.error.generic");
  });
});

describe("putTeamMember", () => {
  it("adds a person, or replaces the one with that id and keeps who asks", () => {
    expect(putTeamMember([row()], row({ id: "v" })).map((m) => m.id)).toEqual(["u", "v"]);
    const next = putTeamMember([row({ isYou: true })], row({ role: "admin", isYou: false }));
    expect(next).toHaveLength(1);
    expect(next[0]).toMatchObject({ role: "admin", isYou: true });
  });
});

describe("joinUrl", () => {
  it("puts the path of an invitation on this site", () => {
    expect(joinUrl("http://api:8080/join/abc_-1", "https://pics.example.com")).toBe(
      "https://pics.example.com/join/abc_-1",
    );
    expect(joinUrl("odd", "https://x")).toBe("odd");
  });
});
