// SPDX-License-Identifier: AGPL-3.0-only
import { createT } from "@/i18n";
import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { Sidebar } from "./Sidebar";

const t = createT("en");

describe("Sidebar", () => {
  it("has a tile with the person and the role, that leads to the profile, above the storage", () => {
    render(
      <Sidebar
        t={t}
        active="shoots"
        user={{ name: "Han Solo", role: "owner" }}
        storage={{ usedBytes: 246_000_000_000, quotaBytes: 500_000_000_000 }}
      />,
    );
    const tile = screen.getByRole("link", { name: "Your profile" });
    expect(tile.getAttribute("href")).toBe("/profile");
    expect(tile.textContent).toContain("Han Solo");
    expect(tile.textContent).toContain("Owner");
    expect(tile.textContent).toContain("HS");
    expect(tile.getAttribute("aria-current")).toBeNull();
    const storage = screen.getByText("Storage");
    expect(tile.compareDocumentPosition(storage) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it("marks the tile as the page we are on at the profile", () => {
    render(<Sidebar t={t} active="profile" user={{ name: "Rey P.", role: "collaborator" }} />);
    expect(screen.getByRole("link", { name: "Your profile" }).getAttribute("aria-current")).toBe(
      "page",
    );
    expect(screen.queryByRole("link", { current: "page", name: "Shoots" })).toBeNull();
  });

  it("has no tile without a user, and keeps the storage", () => {
    render(<Sidebar t={t} active="shoots" storage={{ usedBytes: 1000 }} />);
    expect(screen.queryByRole("link", { name: "Your profile" })).toBeNull();
    expect(screen.getByText("Storage")).toBeTruthy();
  });
});
