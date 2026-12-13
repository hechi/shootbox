// SPDX-License-Identifier: AGPL-3.0-only
import type { Branding } from "@/api/types";
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { act, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { Appearance } from "./Appearance";

vi.mock("next/navigation", () => ({ usePathname: () => "/settings/appearance" }));

const saved: Branding = {
  theme: "dark",
  studioName: "Han Solo",
  proofingCanvasBrightness: 56,
  showColorProfile: true,
  softProof: true,
  clientsMayChangeTheme: false,
};

function show(branding: Branding = saved) {
  return render(
    <I18nProvider locale="en" messages={en}>
      <Appearance branding={branding} />
    </I18nProvider>,
  );
}

const respond = (status: number, body: object = {}) =>
  vi.fn<(url: string, init?: RequestInit) => Promise<Response>>(
    async () => new Response(JSON.stringify(body), { status }),
  );
const save = () =>
  act(async () => fireEvent.click(screen.getByRole("button", { name: "Save changes" })));
const sent = (fetchMock: ReturnType<typeof respond>) =>
  JSON.parse(String(fetchMock.mock.calls[0]![1]?.body));

afterEach(() => vi.unstubAllGlobals());

describe("Appearance", () => {
  it("shows the four themes with the saved one chosen, and the settings as they are", () => {
    show();
    const radios = screen.getAllByRole("radio");
    expect(radios.map((r) => r.getAttribute("aria-label"))).toEqual([
      "Dark",
      "Light",
      "Light gray proofing",
      "Maritime",
    ]);
    expect((screen.getByRole("radio", { name: "Dark" }) as HTMLInputElement).checked).toBe(true);
    expect((screen.getByLabelText("Studio name") as HTMLInputElement).value).toBe("Han Solo");
    expect((screen.getByLabelText("Background brightness") as HTMLInputElement).value).toBe("56");
    expect(screen.getByText("#FFD84D. Shown to clients on share links.")).toBeTruthy();
    expect(
      (screen.getByRole("switch", { name: "Show ICC profile of each photo" }) as HTMLInputElement)
        .checked,
    ).toBe(true);
  });

  it("keeps soft proof and the client theme switch as stored, and does not let them be changed yet", () => {
    show();
    const soft = screen.getByRole("switch", { name: /Soft-proof preview/ }) as HTMLInputElement;
    const clients = screen.getByRole("switch", {
      name: "Allow clients to change theme",
    }) as HTMLInputElement;
    expect([soft.disabled, soft.checked]).toEqual([true, true]);
    expect([clients.disabled, clients.checked]).toEqual([true, false]);
  });

  it("sends only what changed", async () => {
    const f = respond(200, { ...saved, theme: "maritime", proofingCanvasBrightness: 40 });
    vi.stubGlobal("fetch", f);
    show();
    fireEvent.click(screen.getByRole("radio", { name: "Maritime" }));
    fireEvent.change(screen.getByLabelText("Background brightness"), { target: { value: "40" } });
    await save();
    expect(f.mock.calls[0]![0]).toBe("/v1/org/branding");
    expect(f.mock.calls[0]![1]?.method).toBe("PUT");
    expect(sent(f)).toEqual({ theme: "maritime", proofingCanvasBrightness: 40 });
    expect(screen.getByRole("status").textContent).toBe("Saved.");
    // the accent of the new theme is shown, as nothing was chosen
    expect(screen.getByText("#4DB8FF. Shown to clients on share links.")).toBeTruthy();
  });

  it("sends a chosen accent and takes the name back when it is cleared", async () => {
    const f = respond(200, { ...saved, accentColor: "#E5483B" });
    vi.stubGlobal("fetch", f);
    show();
    fireEvent.change(screen.getByLabelText("Accent color"), { target: { value: "#e5483b" } });
    fireEvent.change(screen.getByLabelText("Studio name"), { target: { value: "  " } });
    await save();
    expect(sent(f)).toEqual({ accentColor: "#E5483B", studioName: null });
  });

  it("sends the ICC switch", async () => {
    const f = respond(200, { ...saved, showColorProfile: false });
    vi.stubGlobal("fetch", f);
    show();
    fireEvent.click(screen.getByRole("switch", { name: "Show ICC profile of each photo" }));
    await save();
    expect(sent(f)).toEqual({ showColorProfile: false });
  });

  it("asks nothing of the server when nothing changed", async () => {
    const f = respond(200);
    vi.stubGlobal("fetch", f);
    show();
    await save();
    expect(f).not.toHaveBeenCalled();
    expect(screen.getByRole("status").textContent).toBe("Saved.");
  });

  it("tells a team member who may not change it, and any other failure", async () => {
    vi.stubGlobal("fetch", respond(403));
    show();
    fireEvent.click(screen.getByRole("radio", { name: "Light" }));
    await save();
    expect(screen.getByRole("status").textContent).toBe("Only owners and admins can change this.");
    vi.stubGlobal("fetch", respond(500));
    await save();
    expect(screen.getByRole("status").textContent).toBe("The changes were not saved. Try again.");
    // the choice is still there to try again
    expect((screen.getByRole("radio", { name: "Light" }) as HTMLInputElement).checked).toBe(true);
  });

  it("writes the studio name in the logo tile in two lines", () => {
    const { container } = show();
    const tile = container.querySelector("[aria-hidden='true'][class*='logo']")!;
    expect([...tile.querySelectorAll("span")].map((s) => s.textContent)).toEqual(["Han", "Solo"]);
    fireEvent.change(screen.getByLabelText("Studio name"), {
      target: { value: "Rebel Photo Studio" },
    });
    expect([...tile.querySelectorAll("span")].map((s) => s.textContent)).toEqual([
      "Rebel",
      "Photo Studio",
    ]);
  });

  it("links to a preview in a new tab that follows the choices on the page, saved or not", () => {
    show();
    const link = screen.getByRole("link", { name: /Preview as client/ });
    expect(link).toHaveAttribute("target", "_blank");
    expect(link).toHaveAttribute("rel", "noopener");
    const params = (l: HTMLElement) => new URL(l.getAttribute("href")!, "http://x").searchParams;
    expect(params(link).get("theme")).toBe("dark");
    expect(params(link).get("studio")).toBe("Han Solo");

    fireEvent.click(screen.getByRole("radio", { name: "Maritime" }));
    const after = params(screen.getByRole("link", { name: /Preview as client/ }));
    expect(after.get("theme")).toBe("maritime");
    expect(after.get("accent")).toBe("#4DB8FF");
  });
});
