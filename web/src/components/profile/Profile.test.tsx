// SPDX-License-Identifier: AGPL-3.0-only
import type { UserAppearance } from "@/api/types";
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { act, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { Profile } from "./Profile";

const refresh = vi.fn();
vi.mock("next/navigation", () => ({
  usePathname: () => "/profile",
  useRouter: () => ({ refresh, push: vi.fn() }),
}));

const han = { displayName: "Han Solo", email: "han@rebels.example", role: "owner" } as const;

function show(appearance: UserAppearance = { theme: "dark" }) {
  return render(
    <I18nProvider locale="en" messages={en}>
      <Profile user={han} appearance={appearance} />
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

afterEach(() => {
  vi.unstubAllGlobals();
  refresh.mockClear();
});

describe("Profile", () => {
  it("shows who you are and the saved theme, and says the look is only yours", () => {
    show({ theme: "maritime", accentColor: "#112233" });
    expect(screen.getByText("Han Solo")).toBeTruthy();
    expect(screen.getByText(/han@rebels\.example\s+·\s+Owner/)).toBeTruthy();
    expect(screen.getByRole("radio", { name: "Maritime" })).toHaveProperty("checked", true);
    expect(screen.getByText("#112233, your own accent.")).toBeTruthy();
    expect(screen.getByText(/Only you see this\./)).toBeTruthy();
  });

  it("names the theme's own accent when none is chosen, and cannot reset it", () => {
    show();
    expect(screen.getByText("#FFD84D, the accent of the Dark theme.")).toBeTruthy();
    expect(
      (screen.getByRole("button", { name: "Use the theme's accent" }) as HTMLButtonElement)
        .disabled,
    ).toBe(true);
  });

  it("saves only what changed to the user's own endpoint, and draws the page again", async () => {
    const f = respond(200, { theme: "light" });
    vi.stubGlobal("fetch", f);
    show();
    fireEvent.click(screen.getByRole("radio", { name: "Light" }));
    await save();
    expect(f.mock.calls[0]![0]).toBe("/v1/me/appearance");
    expect(f.mock.calls[0]![1]?.method).toBe("PUT");
    expect(sent(f)).toEqual({ theme: "light" });
    expect(screen.getByRole("status").textContent).toBe("Saved.");
    expect(refresh).toHaveBeenCalledTimes(1);
  });

  it("takes the chosen accent back to the theme's own with null", async () => {
    const f = respond(200, { theme: "dark" });
    vi.stubGlobal("fetch", f);
    show({ theme: "dark", accentColor: "#112233" });
    fireEvent.click(screen.getByRole("button", { name: "Use the theme's accent" }));
    await save();
    expect(sent(f)).toEqual({ accentColor: null });
  });

  it("sends nothing when nothing changed", async () => {
    const f = respond(200);
    vi.stubGlobal("fetch", f);
    show();
    await save();
    expect(f).not.toHaveBeenCalled();
    expect(screen.getByRole("status").textContent).toBe("Saved.");
  });

  it("says so when the look was not saved, and keeps the page as it is", async () => {
    vi.stubGlobal("fetch", respond(500));
    show();
    fireEvent.click(screen.getByRole("radio", { name: "Light" }));
    await save();
    expect(screen.getByRole("status").textContent).toBe("The changes were not saved. Try again.");
    expect(refresh).not.toHaveBeenCalled();
  });
});
