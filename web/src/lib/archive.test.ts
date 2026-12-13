// SPDX-License-Identifier: AGPL-3.0-only
import type { Shoot } from "@/api/types";
import { createT } from "@/i18n";
import { describe, expect, it } from "vitest";
import { archiveLine, mayArchive, restoredStatus } from "./archive";

const t = createT("en");
const shoot: Shoot = {
  id: "a1",
  name: "Mos Espa portraits",
  clientName: "Tatooine Sports",
  mode: "collaboration",
  status: "archived",
  assetCount: 41,
  enabledTools: {},
  createdAt: "2026-01-10T12:00:00Z",
  updatedAt: "2026-06-14T12:00:00Z",
};

describe("mayArchive", () => {
  it("is for the owner and admins", () => {
    expect(mayArchive("owner")).toBe(true);
    expect(mayArchive("admin")).toBe(true);
    expect(mayArchive("collaborator")).toBe(false);
    expect(mayArchive("client")).toBe(false);
    expect(mayArchive(undefined)).toBe(false);
  });
});

describe("restoredStatus", () => {
  it("is as live as the mode says", () => {
    expect(restoredStatus("collaboration")).toBe("collaborating");
    expect(restoredStatus("presentation")).toBe("presenting");
  });
});

describe("archiveLine", () => {
  it("tells client, files and the day", () => {
    expect(archiveLine(t, shoot)).toBe("Tatooine Sports  ·  41 files  ·  Archived 14 Jun 2026");
  });
  it("leaves out a client that is not named and says one file", () => {
    expect(archiveLine(t, { ...shoot, clientName: undefined, assetCount: 1 })).toBe(
      "1 file  ·  Archived 14 Jun 2026",
    );
  });
});
