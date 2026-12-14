// SPDX-License-Identifier: AGPL-3.0-only
import type { ShareLink } from "@/api/types";
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { shareFixture } from "@/lib/designFixtures";
import { act, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, beforeAll, describe, expect, it, vi } from "vitest";
import { ShareButton } from "./ShareDialog";

const refresh = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ refresh, push: vi.fn() }) }));

beforeAll(() => {
  // jsdom has no <dialog> behavior
  HTMLDialogElement.prototype.showModal = function () {
    this.setAttribute("open", "");
  };
  HTMLDialogElement.prototype.close = function () {
    this.removeAttribute("open");
  };
});

type Call = [string, RequestInit | undefined];
function server(links: ShareLink[], patched: Partial<ShareLink> = {}) {
  const calls: Call[] = [];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string, init?: RequestInit) => {
      calls.push([url, init]);
      if (url.endsWith("/members"))
        return new Response(JSON.stringify({ items: [] }), { status: 200 });
      if (url.endsWith("/shares") && (!init || init.method === undefined)) {
        return new Response(JSON.stringify({ items: links }), { status: 200 });
      }
      if (url.endsWith("/shares"))
        return new Response(JSON.stringify({ ...shareFixture.link, id: "made" }), { status: 201 });
      if (url.startsWith("/v1/shares/"))
        return new Response(JSON.stringify({ ...links[0], ...patched }), { status: 200 });
      return new Response("{}", { status: 200 });
    }),
  );
  return calls;
}

const open = async () => {
  render(
    <I18nProvider locale="en" messages={en}>
      <ShareButton initialView="link" shootId="s1" mode="collaboration" tools={{}} />
    </I18nProvider>,
  );
  await act(async () => fireEvent.click(screen.getByRole("button", { name: "Share" })));
};

afterEach(() => {
  vi.unstubAllGlobals();
  refresh.mockReset();
});

describe("ShareDialog", () => {
  it("shows the link with the settings it has", async () => {
    server([shareFixture.link]);
    await open();
    expect(await screen.findByLabelText("Link to the gallery")).toBeTruthy();
    expect((screen.getByLabelText("Link to the gallery") as HTMLInputElement).value).toBe(
      `${window.location.origin}/s/summer-campaign-x7K2`,
    );
    expect(screen.getByRole("radio", { name: /Collaboration/ }).getAttribute("aria-checked")).toBe(
      "true",
    );
    expect((screen.getByRole("switch", { name: "Comments" }) as HTMLInputElement).checked).toBe(
      true,
    );
    expect((screen.getByRole("switch", { name: "Downloads" }) as HTMLInputElement).checked).toBe(
      false,
    );
    expect((screen.getByLabelText("Expires") as HTMLInputElement).value).toBe("2027-01-30");
    expect(screen.getByLabelText("Password").getAttribute("placeholder")).toBe("••••••••");
    // not built yet: shown, and not to be switched
    expect((screen.getByRole("switch", { name: "Watermark" }) as HTMLInputElement).disabled).toBe(
      true,
    );
  });

  it("offers to make a link when the gallery has none, and makes it", async () => {
    const calls = server([]);
    await open();
    await act(async () =>
      fireEvent.click(await screen.findByRole("button", { name: "Make a link" })),
    );
    expect(calls.at(-1)?.[0]).toBe("/v1/shoots/s1/shares");
    expect(JSON.parse(String(calls.at(-1)?.[1]?.body))).toEqual({ role: "client" });
    expect(await screen.findByLabelText("Link to the gallery")).toBeTruthy();
  });

  it("switches a tool of the link, and the shoot's when the shoot has it off", async () => {
    const calls = server([shareFixture.link], {
      permissions: { ...shareFixture.link.permissions, downloads: true },
    });
    render(
      <I18nProvider locale="en" messages={en}>
        <ShareButton
          initialView="link"
          shootId="s1"
          mode="collaboration"
          tools={{ downloads: false }}
        />
      </I18nProvider>,
    );
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Share" })));
    await act(async () =>
      fireEvent.click(await screen.findByRole("switch", { name: "Downloads" })),
    );
    const bodies = calls.slice(1).map((c) => [c[0], c[1]?.method, JSON.parse(String(c[1]?.body))]);
    expect(bodies).toEqual([
      ["/v1/shoots/s1", "PATCH", { enabledTools: { downloads: true } }],
      ["/v1/shares/l1", "PATCH", { permissions: { downloads: true } }],
    ]);
    expect((screen.getByRole("switch", { name: "Downloads" }) as HTMLInputElement).checked).toBe(
      true,
    );
  });

  it("changes the mode of the shoot and takes it back when that fails", async () => {
    server([shareFixture.link]);
    await open();
    await screen.findByLabelText("Link to the gallery");
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => new Response("{}", { status: 500 })),
    );
    await act(async () => fireEvent.click(screen.getByRole("radio", { name: /Presentation/ })));
    expect(screen.getByRole("radio", { name: /Collaboration/ }).getAttribute("aria-checked")).toBe(
      "true",
    );
    expect(screen.getByRole("alert").textContent).toBe("That change was not saved. Try again.");
  });

  it("sets and removes the password, and refuses a short one", async () => {
    const calls = server([shareFixture.link]);
    await open();
    const field = await screen.findByLabelText("Password");
    fireEvent.change(field, { target: { value: "abc" } });
    await act(async () => fireEvent.blur(field));
    expect(screen.getByRole("alert").textContent).toBe("Use at least 6 characters.");
    expect(calls.filter((c) => c[1]?.method === "PATCH")).toHaveLength(0);
    fireEvent.change(field, { target: { value: "secret1" } });
    await act(async () => fireEvent.keyDown(field, { key: "Enter" }));
    expect(JSON.parse(String(calls.at(-1)?.[1]?.body))).toEqual({ password: "secret1" });
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Remove" })));
    expect(JSON.parse(String(calls.at(-1)?.[1]?.body))).toEqual({ password: null });
  });

  it("sets and clears the end date", async () => {
    const calls = server([shareFixture.link]);
    await open();
    const date = await screen.findByLabelText("Expires");
    await act(async () => fireEvent.change(date, { target: { value: "2027-02-01" } }));
    expect(JSON.parse(String(calls.at(-1)?.[1]?.body))).toEqual({
      expiresAt: "2027-02-01T23:59:59Z",
    });
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Never" })));
    expect(JSON.parse(String(calls.at(-1)?.[1]?.body))).toEqual({ expiresAt: null });
  });

  it("copies the link, and refreshes the gallery when something changed", async () => {
    server([shareFixture.link]);
    const writeText = vi.fn(async () => {});
    Object.defineProperty(navigator, "clipboard", { value: { writeText }, configurable: true });
    await open();
    await screen.findByLabelText("Link to the gallery");
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Copy link" })));
    expect(writeText).toHaveBeenCalledWith(`${window.location.origin}/s/summer-campaign-x7K2`);
    expect(screen.getByRole("button", { name: "Copied" })).toBeTruthy();
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Done" })));
    expect(refresh).not.toHaveBeenCalled();
    // opened again, and this time something is changed
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Share" })));
    await act(async () =>
      fireEvent.click(await screen.findByRole("radio", { name: /Presentation/ })),
    );
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Done" })));
    await waitFor(() => expect(refresh).toHaveBeenCalled());
  });

  it("switches your branding on the link, and takes it back when that fails", async () => {
    const calls = server([shareFixture.link], { useBranding: false });
    await open();
    const branding = (await screen.findByRole("switch", {
      name: "Your branding",
    })) as HTMLInputElement;
    expect(branding.disabled).toBe(false);
    expect(branding.checked).toBe(true);
    await act(async () => fireEvent.click(branding));
    expect(JSON.parse(String(calls.at(-1)?.[1]?.body))).toEqual({ useBranding: false });
    expect(calls.at(-1)?.[0]).toBe("/v1/shares/l1");
    expect(branding.checked).toBe(false);
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => new Response("{}", { status: 500 })),
    );
    await act(async () => fireEvent.click(branding));
    expect(branding.checked).toBe(false);
    expect(screen.getByRole("alert").textContent).toBe("That change was not saved. Try again.");
  });

  it("switches the colored flags of the gallery, and takes it back when that fails", async () => {
    const calls = server([shareFixture.link]);
    await open();
    const flags = (await screen.findByRole("switch", {
      name: /^Colored flags/,
    })) as HTMLInputElement;
    expect(screen.getByText("Yes green, Maybe yellow, No red")).toBeTruthy();
    expect(flags.disabled).toBe(false);
    expect(flags.checked).toBe(true); // on unless the gallery says no
    await act(async () => fireEvent.click(flags));
    // a setting of the gallery, not of the link
    expect(calls.at(-1)?.[0]).toBe("/v1/shoots/s1");
    expect(calls.at(-1)?.[1]?.method).toBe("PATCH");
    expect(JSON.parse(String(calls.at(-1)?.[1]?.body))).toEqual({
      enabledTools: { coloredFlags: false },
    });
    expect(flags.checked).toBe(false);
    await act(async () => fireEvent.click(flags));
    expect(JSON.parse(String(calls.at(-1)?.[1]?.body))).toEqual({
      enabledTools: { coloredFlags: true },
    });
    expect(flags.checked).toBe(true);
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => new Response("{}", { status: 500 })),
    );
    await act(async () => fireEvent.click(flags));
    expect(flags.checked).toBe(true);
    expect(screen.getByRole("alert").textContent).toBe("That change was not saved. Try again.");
  });

  it("shows the colored flags off when the gallery has them off", async () => {
    server([shareFixture.link]);
    render(
      <I18nProvider locale="en" messages={en}>
        <ShareButton
          initialView="link"
          shootId="s1"
          mode="collaboration"
          tools={{ coloredFlags: false }}
        />
      </I18nProvider>,
    );
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Share" })));
    const flags = (await screen.findByRole("switch", {
      name: /^Colored flags/,
    })) as HTMLInputElement;
    expect(flags.checked).toBe(false);
  });

  it("starts with the people, goes to the settings of the link and back", async () => {
    const calls = server([shareFixture.link]);
    render(
      <I18nProvider locale="en" messages={en}>
        <ShareButton shootId="s1" mode="collaboration" tools={{}} />
      </I18nProvider>,
    );
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Share" })));
    expect(await screen.findByRole("heading", { name: "Share shoot" })).toBeTruthy();
    expect(calls.some(([url]) => url === "/v1/shoots/s1/members")).toBe(true);
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Link settings" })));
    expect(await screen.findByRole("heading", { name: "Share gallery" })).toBeTruthy();
    expect(screen.getByLabelText("Link to the gallery")).toBeTruthy();
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "‹ People" })));
    expect(await screen.findByRole("heading", { name: "Share shoot" })).toBeTruthy();
  });

  it("lets guests make an account from the people view, and takes it back when that fails", async () => {
    const calls = server([shareFixture.link], { guestsMayRegister: true });
    render(
      <I18nProvider locale="en" messages={en}>
        <ShareButton shootId="s1" mode="collaboration" tools={{}} />
      </I18nProvider>,
    );
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Share" })));
    const guests = (await screen.findByRole("switch", {
      name: "Guests may create an account",
    })) as HTMLInputElement;
    expect(guests.checked).toBe(false);
    await act(async () => fireEvent.click(guests));
    expect(calls.at(-1)?.[0]).toBe("/v1/shares/l1");
    expect(JSON.parse(String(calls.at(-1)?.[1]?.body))).toEqual({ guestsMayRegister: true });
    expect(guests.checked).toBe(true);
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => new Response("{}", { status: 500 })),
    );
    await act(async () => fireEvent.click(guests));
    expect(guests.checked).toBe(true);
  });
});
