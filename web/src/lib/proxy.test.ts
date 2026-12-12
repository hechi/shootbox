// SPDX-License-Identifier: AGPL-3.0-only
import { describe, expect, it } from "vitest";
import { cookieValue, forwardHeaders, guestHeaders, rewriteLocation, sameOrigin } from "./proxy";

describe("forwardHeaders", () => {
  it("passes the session and range headers and drops the rest", () => {
    const out = forwardHeaders(
      new Headers({
        cookie: "sb_session=1",
        "x-share-session": "s",
        range: "bytes=0-9",
        host: "web",
        origin: "x",
        "x-evil": "1",
      }),
    );
    expect(out.get("cookie")).toBe("sb_session=1");
    expect(out.get("x-share-session")).toBe("s");
    expect(out.get("range")).toBe("bytes=0-9");
    expect(out.get("host")).toBeNull();
    expect(out.get("origin")).toBeNull();
    expect(out.get("x-evil")).toBeNull();
  });
});

describe("sameOrigin", () => {
  it("allows reads from anywhere", () => {
    expect(sameOrigin("GET", new Headers({ origin: "https://evil.example", host: "a" }))).toBe(
      true,
    );
  });
  it("allows a write from this site and one without an origin", () => {
    expect(
      sameOrigin("POST", new Headers({ origin: "https://a.example", host: "a.example" })),
    ).toBe(true);
    expect(sameOrigin("DELETE", new Headers({ host: "a.example" }))).toBe(true);
  });
  it("refuses a write from another site or a broken origin", () => {
    expect(
      sameOrigin("POST", new Headers({ origin: "https://evil.example", host: "a.example" })),
    ).toBe(false);
    expect(sameOrigin("PUT", new Headers({ origin: "nonsense", host: "a.example" }))).toBe(false);
  });
});

describe("rewriteLocation", () => {
  it("keeps addresses of the server on this site", () => {
    expect(rewriteLocation("http://localhost:8080/v1/x?y=1", "http://localhost:8080")).toBe(
      "/v1/x?y=1",
    );
    expect(rewriteLocation("/v1/x", "http://localhost:8080")).toBe("/v1/x");
  });
  it("leaves other addresses alone", () => {
    expect(rewriteLocation("https://cdn.example/a", "http://localhost:8080")).toBe(
      "https://cdn.example/a",
    );
  });
});

describe("guestHeaders", () => {
  it("turns the guest cookie into the share session and drops the other cookies", () => {
    const out = guestHeaders(
      new Headers({ cookie: "sb_session=staff; sb_guest=g%2B1", range: "bytes=0-1" }),
    );
    expect(out.get("x-share-session")).toBe("g+1");
    expect(out.get("cookie")).toBeNull();
    expect(out.get("range")).toBe("bytes=0-1");
  });
  it("does not pass a session the page set itself", () => {
    const out = guestHeaders(
      new Headers({ "x-share-session": "forged", authorization: "Bearer x" }),
    );
    expect(out.get("x-share-session")).toBeNull();
    expect(out.get("authorization")).toBeNull();
  });
  it("reads cookies", () => {
    expect(cookieValue("a=1; b=2", "b")).toBe("2");
    expect(cookieValue("ab=1", "a")).toBeUndefined();
    expect(cookieValue(null, "a")).toBeUndefined();
  });
});
