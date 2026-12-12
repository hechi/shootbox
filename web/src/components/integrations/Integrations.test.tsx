// SPDX-License-Identifier: AGPL-3.0-only
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { integrationsFixture as f } from "@/lib/designFixtures";
import { act, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { Integrations } from "./Integrations";

const show = (keys = f.keys) =>
  render(
    <I18nProvider locale="en" messages={en}>
      <Integrations keys={keys} origin={f.origin} now={f.now} />
    </I18nProvider>,
  );

afterEach(() => vi.unstubAllGlobals());

describe("Integrations", () => {
  it("shows the keys, the mapping and the sync rules", () => {
    show();
    const row = screen.getByRole("row", { name: /shootbox-cli/ });
    expect(within(row).getByText("read, write")).toBeTruthy();
    expect(within(row).getByText("2 min ago")).toBeTruthy();
    expect(
      within(screen.getByRole("row", { name: /Darktable plugin/ })).getByText("never"),
    ).toBeTruthy();
    expect(
      screen.getByText("$ shootbox login --server https://pics.example.com", { exact: false }),
    ).toBeTruthy();
    expect(screen.getByText("Darktable purple")).toBeTruthy();
    expect(screen.getByText("Lua plugin: planned")).toBeTruthy();
    expect(screen.getByText("Hearts, comments")).toBeTruthy();
    // tabs that are not built are shown, and say so
    expect(screen.getByRole("tab", { name: "Webhooks" }).getAttribute("aria-disabled")).toBe(
      "true",
    );
    expect(screen.getByRole("tab", { name: "API keys" }).getAttribute("aria-selected")).toBe(
      "true",
    );
  });

  it("makes a key, shows its secret once, and lists it", async () => {
    const fetch = vi.fn(
      async () =>
        new Response(
          JSON.stringify({
            id: "k9",
            name: "studio laptop",
            scopes: ["read", "write"],
            createdAt: "",
            lastUsedAt: null,
            secret: "sbk_secret",
          }),
          { status: 201 },
        ),
    );
    vi.stubGlobal("fetch", fetch);
    show([]);
    expect(
      screen.getByText("No keys yet. Make one for the command line or a plugin."),
    ).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "+ New key" }));
    fireEvent.change(screen.getByLabelText("Name of the key"), {
      target: { value: "studio laptop" },
    });
    // read and write are on at first, labels is off
    expect((screen.getByRole("checkbox", { name: /labels/ }) as HTMLInputElement).checked).toBe(
      false,
    );
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Make key" })));
    expect(fetch).toHaveBeenCalledWith(
      "/v1/api-keys",
      expect.objectContaining({
        method: "POST",
        body: '{"name":"studio laptop","scopes":["read","write"]}',
      }),
    );
    expect(screen.getByText("sbk_secret")).toBeTruthy();
    expect(screen.getByRole("row", { name: /studio laptop/ })).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Done" }));
    expect(screen.queryByText("sbk_secret")).toBeNull();
  });

  it("says when a key was not made, and revokes a key", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => new Response("{}", { status: 422 })),
    );
    show();
    fireEvent.click(screen.getByRole("button", { name: "+ New key" }));
    fireEvent.change(screen.getByLabelText("Name of the key"), { target: { value: "x" } });
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Make key" })));
    expect(screen.getByRole("alert").textContent).toBe(
      "The key was not made. Check the name and try again.",
    );

    const revoke = vi.fn(async () => new Response(null, { status: 204 }));
    vi.stubGlobal("fetch", revoke);
    await act(async () =>
      fireEvent.click(screen.getByRole("button", { name: "Revoke Backup script" })),
    );
    expect(revoke).toHaveBeenCalledWith("/v1/api-keys/k3", { method: "DELETE" });
    expect(screen.queryByRole("row", { name: /Backup script/ })).toBeNull();
  });
});
