// SPDX-License-Identifier: AGPL-3.0-only
import { describe, expect, it } from "vitest";
import { inviteMode, inviteTarget } from "./invite";

describe("inviteMode", () => {
  it("makes an account for an address that has none", () => {
    expect(inviteMode({ accountExists: false, email: "pat@example.org" }, null)).toBe("create");
    expect(
      inviteMode({ accountExists: false, email: "pat@example.org" }, "other@example.org"),
    ).toBe("create");
  });
  it("asks an account to sign in, unless it is signed in already", () => {
    const info = { accountExists: true, email: "Pat@Example.org" };
    expect(inviteMode(info, null)).toBe("signIn");
    expect(inviteMode(info, "rey@example.org")).toBe("signIn");
    expect(inviteMode(info, "pat@example.org")).toBe("signedIn");
  });
});

describe("inviteTarget", () => {
  it("takes a client to the gallery on this site, and a collaborator to the shoot", () => {
    expect(
      inviteTarget("client", { shootId: "s1", shareUrl: "https://pics.example.com/s/tok123" }),
    ).toBe("/s/tok123");
    expect(inviteTarget("client", { shootId: "s1" })).toBe("/shoots/s1");
    expect(inviteTarget("collaborator", { shootId: "s1", shareUrl: "https://x/s/tok" })).toBe(
      "/shoots/s1",
    );
    expect(inviteTarget("client", { shootId: "s1", shareUrl: "not an address" })).toBe(
      "not an address",
    );
  });
});
