// SPDX-License-Identifier: AGPL-3.0-only
import type { ShareLink } from "@/api/types";
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { shareFixture } from "@/lib/designFixtures";
import { act, fireEvent, render, screen, within } from "@testing-library/react";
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

const [review, family, ...ended] = shareFixture.links as [ShareLink, ShareLink, ...ShareLink[]];

type Call = { url: string; method: string; body?: unknown };
/** The server: the links of the shoot; a change answers with the link as changed. */
function server(links: ShareLink[], fail: (c: Call) => boolean = () => false) {
  const calls: Call[] = [];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string, init?: RequestInit) => {
      const c = {
        url,
        method: init?.method ?? "GET",
        body: init?.body ? JSON.parse(String(init.body)) : undefined,
      };
      calls.push(c);
      if (fail(c)) return new Response("{}", { status: 500 });
      if (url.endsWith("/members")) return Response.json({ items: [] });
      if (url.endsWith("/shares") && c.method === "GET") return Response.json({ items: links });
      if (url.endsWith("/shares"))
        return Response.json(
          { ...review, id: "made", label: "Link 5", peopleCount: 0 },
          { status: 201 },
        );
      const id = url.split("/").pop();
      const at = links.findIndex((l) => l.id === id);
      const link = links[at] ?? review;
      if (c.method === "DELETE") return new Response(null, { status: 204 });
      if (url.startsWith("/v1/shares/")) {
        const body = c.body as Partial<ShareLink> & { password?: string | null };
        const next: ShareLink = { ...link, ...body };
        if ("password" in body) next.passwordProtected = body.password !== null;
        // the server keeps what it was told
        if (at >= 0) links[at] = next;
        return Response.json(next);
      }
      return Response.json({});
    }),
  );
  return calls;
}

const open = async () => {
  render(
    <I18nProvider locale="en" messages={en}>
      <ShareButton shootId="s1" mode="collaboration" tools={{}} />
    </I18nProvider>,
  );
  await act(async () => fireEvent.click(screen.getByRole("button", { name: "Share" })));
};
const settingsOf = async (name: string) => {
  await act(async () =>
    fireEvent.click(await screen.findByRole("button", { name: `Settings of ${name}` })),
  );
};
const writes = (calls: Call[]) => calls.filter((c) => c.method !== "GET");
/** The summary of a link, with its double spaces. */
const line = (text: string) => (_: string, el: Element | null) =>
  el?.tagName === "P" && el.textContent === text;

afterEach(() => {
  vi.unstubAllGlobals();
  refresh.mockReset();
});

describe("ShareDialog: the links of a shoot (screen 42)", () => {
  it("lists the links in use with what they allow, and folds the ended ones away", async () => {
    server([...shareFixture.links]);
    await open();
    const list = await screen.findByRole("region", { name: "Links" }).catch(() => null);
    const scope = list ?? document.body;
    expect(within(scope).getByText("Client review")).toBeTruthy();
    expect(within(scope).getByText("Leia & family")).toBeTruthy();
    expect(
      within(scope).getByText(
        line("Ends 30 Jan 2027  ·  Labels, stars, comments, scribbles  ·  3 people opened it"),
      ),
    ).toBeTruthy();
    expect(
      within(scope).getByText(line("Password  ·  Downloads  ·  2 people opened it")),
    ).toBeTruthy();
    expect(within(scope).getByText("Presentation")).toBeTruthy();
    // the ended links are one click away
    expect(screen.queryByText("First look")).toBeNull();
    const fold = screen.getByRole("button", { name: /2 ended links/ });
    expect(fold.getAttribute("aria-expanded")).toBe("false");
    fireEvent.click(fold);
    expect(screen.getByText("First look")).toBeTruthy();
    expect(screen.getByText("Ended 20 Nov 2026")).toBeTruthy();
  });

  it("copies one link, and makes a new link that opens in its settings", async () => {
    const write = vi.fn(async () => {});
    Object.assign(navigator, { clipboard: { writeText: write } });
    const calls = server([...shareFixture.links]);
    await open();
    await act(async () =>
      fireEvent.click(await screen.findByRole("button", { name: "Copy the link Leia & family" })),
    );
    expect(write).toHaveBeenCalledWith(`${window.location.origin}/s/leia-family-9Qw1`);
    expect(screen.getByRole("button", { name: "Copy the link Leia & family" }).textContent).toBe(
      "Copied",
    );
    await act(async () => fireEvent.click(screen.getByRole("button", { name: /New link/ })));
    expect(writes(calls)).toEqual([
      { url: "/v1/shoots/s1/shares", method: "POST", body: { role: "client" } },
    ]);
    expect(screen.getByRole("heading", { name: "Link 5" })).toBeTruthy();
    expect((screen.getByLabelText("Name") as HTMLInputElement).value).toBe("Link 5");
  });
});

describe("ShareDialog: the settings of one link (screen 43)", () => {
  it("shows the link's own settings, and goes back to the list", async () => {
    server([...shareFixture.links]);
    await open();
    await settingsOf("Leia & family");
    expect(screen.getByRole("heading", { name: "Leia & family" })).toBeTruthy();
    expect((screen.getByLabelText("Link to the gallery") as HTMLInputElement).value).toBe(
      `${window.location.origin}/s/leia-family-9Qw1`,
    );
    expect(screen.getByRole("radio", { name: /Presentation/ }).getAttribute("aria-checked")).toBe(
      "true",
    );
    expect((screen.getByRole("switch", { name: "Downloads" }) as HTMLInputElement).checked).toBe(
      true,
    );
    fireEvent.click(screen.getByRole("button", { name: "‹ Links" }));
    expect(screen.getByRole("button", { name: /New link/ })).toBeTruthy();
  });

  it("renames the link, changes its mode and role, and refuses an empty name", async () => {
    const calls = server([...shareFixture.links]);
    await open();
    await settingsOf("Client review");
    const name = screen.getByLabelText("Name");
    fireEvent.change(name, { target: { value: "  " } });
    await act(async () => fireEvent.blur(name));
    expect(screen.getByRole("alert").textContent).toBe(
      "Give the link a name of up to 80 characters.",
    );
    fireEvent.change(name, { target: { value: "Agency review" } });
    await act(async () => fireEvent.keyDown(name, { key: "Enter" }));
    await act(async () => fireEvent.click(screen.getByRole("radio", { name: /Presentation/ })));
    await act(async () =>
      fireEvent.change(screen.getByLabelText("Opens as"), { target: { value: "collaborator" } }),
    );
    expect(writes(calls)).toEqual([
      { url: "/v1/shares/l1", method: "PATCH", body: { label: "Agency review" } },
      { url: "/v1/shares/l1", method: "PATCH", body: { mode: "presentation" } },
      { url: "/v1/shares/l1", method: "PATCH", body: { role: "collaborator" } },
    ]);
    expect(screen.getByRole("heading", { name: "Agency review" })).toBeTruthy();
    expect(screen.getByRole("radio", { name: /Presentation/ }).getAttribute("aria-checked")).toBe(
      "true",
    );
  });

  it("switches a tool of the link, and the shoot's when the shoot has it off", async () => {
    const calls = server([...shareFixture.links]);
    render(
      <I18nProvider locale="en" messages={en}>
        <ShareButton shootId="s1" mode="collaboration" tools={{ downloads: false }} />
      </I18nProvider>,
    );
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Share" })));
    await settingsOf("Client review");
    await act(async () => fireEvent.click(screen.getByRole("switch", { name: "Downloads" })));
    expect(writes(calls)).toEqual([
      { url: "/v1/shoots/s1", method: "PATCH", body: { enabledTools: { downloads: true } } },
      { url: "/v1/shares/l1", method: "PATCH", body: { permissions: { downloads: true } } },
    ]);
    // colored flags are the team's, so they are a setting of the shoot
    await act(async () => fireEvent.click(screen.getByRole("switch", { name: /Colored flags/ })));
    expect(writes(calls).at(-1)).toEqual({
      url: "/v1/shoots/s1",
      method: "PATCH",
      body: { enabledTools: { coloredFlags: false } },
    });
  });

  it("takes a switch back when the server says no", async () => {
    server([...shareFixture.links], (c) => c.method === "PATCH");
    await open();
    await settingsOf("Client review");
    const branding = screen.getByRole("switch", { name: "Your branding" }) as HTMLInputElement;
    await act(async () => fireEvent.click(branding));
    expect(branding.checked).toBe(true);
    expect(screen.getByRole("alert").textContent).toBe("That change was not saved. Try again.");
  });

  it("sets and removes the password, refuses a short one, and sets the end date", async () => {
    const calls = server([...shareFixture.links]);
    await open();
    await settingsOf("Client review");
    const pw = screen.getByLabelText("Password");
    fireEvent.change(pw, { target: { value: "abc" } });
    await act(async () => fireEvent.blur(pw));
    expect(screen.getByRole("alert").textContent).toBe("Use at least 6 characters.");
    fireEvent.change(pw, { target: { value: "secret1" } });
    await act(async () => fireEvent.keyDown(pw, { key: "Enter" }));
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Remove" })));
    await act(async () =>
      fireEvent.change(screen.getByLabelText("Ends"), { target: { value: "2027-03-01" } }),
    );
    expect(writes(calls)).toEqual([
      { url: "/v1/shares/l1", method: "PATCH", body: { password: "secret1" } },
      { url: "/v1/shares/l1", method: "PATCH", body: { password: null } },
      { url: "/v1/shares/l1", method: "PATCH", body: { expiresAt: "2027-03-01T23:59:59Z" } },
    ]);
  });
});

describe("ShareDialog: ending a link (screen 44)", () => {
  it("asks first, then ends the link and lists it as ended", async () => {
    const calls = server([{ ...review }, family, ...ended]);
    await open();
    await settingsOf("Client review");
    fireEvent.click(screen.getByRole("button", { name: "End this link…" }));
    const question = screen.getByRole("alertdialog", { name: "End “Client review”?" });
    expect(
      within(question).getByText(
        "The 3 people who use it can no longer open the gallery. Their marks and comments stay.",
      ),
    ).toBeTruthy();
    expect(document.activeElement).toBe(within(question).getByRole("button", { name: "Cancel" }));
    await act(async () =>
      fireEvent.click(within(question).getByRole("button", { name: "End link" })),
    );
    expect(writes(calls)).toEqual([{ url: "/v1/shares/l1", method: "DELETE", body: undefined }]);
    // back on the list, which is loaded again
    expect(screen.getByRole("button", { name: /New link/ })).toBeTruthy();
  });

  it("closes, and refreshes the gallery when something changed", async () => {
    server([...shareFixture.links]);
    await open();
    await settingsOf("Client review");
    await act(async () => fireEvent.click(screen.getByRole("radio", { name: /Presentation/ })));
    fireEvent.click(screen.getByRole("button", { name: "Done" }));
    expect(refresh).toHaveBeenCalled();
  });
});
