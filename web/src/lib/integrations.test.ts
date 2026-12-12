// SPDX-License-Identifier: AGPL-3.0-only
import { createT } from "@/i18n";
import { describe, expect, it } from "vitest";
import { cliLines, keyTime, labelMapping, originOf, scopeText } from "./integrations";

const t = createT("en");
const now = new Date("2026-12-12T12:00:00Z");

describe("keys", () => {
  it("lists the scopes in a fixed order", () => {
    expect(scopeText(t, ["labels", "read", "write"])).toBe("read, write, labels");
    expect(scopeText(t, ["read"])).toBe("read");
  });
  it("tells when a key was last used", () => {
    expect(keyTime(t, null, now)).toBe("never");
    expect(keyTime(t, undefined, now)).toBe("never");
    expect(keyTime(t, "2026-12-12T11:59:50Z", now)).toBe("just now");
    expect(keyTime(t, "2026-12-12T11:58:00Z", now)).toBe("2 min ago");
    expect(keyTime(t, "2026-12-12T09:00:00Z", now)).toBe("3 h ago");
    expect(keyTime(t, "2026-12-11T11:00:00Z", now)).toBe("1 day ago");
    expect(keyTime(t, "2026-12-09T12:00:00Z", now)).toBe("3 days ago");
  });
});

describe("the page's texts", () => {
  it("maps the five labels in Darktable order", () => {
    expect(labelMapping).toEqual(["red", "yellow", "green", "blue", "purple"]);
  });
  it("shows the address of this server in the command line", () => {
    expect(cliLines("https://pics.example.com")[0]?.text).toBe(
      "$ shootbox login --server https://pics.example.com",
    );
  });
  it("finds the address from the request, also behind a proxy", () => {
    const h = (o: Record<string, string>) => ({ get: (n: string) => o[n] ?? null });
    expect(originOf(h({ host: "localhost:3000" }))).toBe("http://localhost:3000");
    expect(originOf(h({ host: "pics.example.com" }))).toBe("https://pics.example.com");
    expect(
      originOf(
        h({
          host: "web:3000",
          "x-forwarded-host": "pics.example.com",
          "x-forwarded-proto": "https",
        }),
      ),
    ).toBe("https://pics.example.com");
  });
});
