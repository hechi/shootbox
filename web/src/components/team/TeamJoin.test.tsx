// SPDX-License-Identifier: AGPL-3.0-only
import type { TeamInvitationInfo } from "@/api/types";
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { act, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { TeamJoin } from "./TeamJoin";

const info: TeamInvitationInfo = {
  studioName: "Rebel Photo",
  role: "collaborator",
  email: "luke@rebels.example",
  invitedBy: "Han Solo",
};
const assign = vi.fn();

function show() {
  render(
    <I18nProvider locale="en" messages={en}>
      <TeamJoin token="tok" info={info} />
    </I18nProvider>,
  );
}

async function fill(name: string, password: string) {
  fireEvent.change(screen.getByLabelText("Your name"), { target: { value: name } });
  fireEvent.change(screen.getByLabelText("Password, 12 characters or more"), {
    target: { value: password },
  });
  await act(async () => {
    fireEvent.click(screen.getByRole("button", { name: "Create account" }));
  });
}

beforeEach(() => {
  vi.stubGlobal("location", { ...window.location, assign });
});
afterEach(() => {
  vi.unstubAllGlobals();
  assign.mockReset();
});

describe("TeamJoin", () => {
  it("says who invited, as what, and for which address", () => {
    show();
    expect(screen.getByText(/Han Solo invited you to join the team as Collaborator/)).toBeTruthy();
    expect(screen.getByText(/luke@rebels.example/)).toBeTruthy();
  });

  it("asks for a name and a long password before it calls the server", async () => {
    const f = vi.fn();
    vi.stubGlobal("fetch", f);
    show();
    await fill("   ", "a long passphrase here");
    expect(screen.getByRole("alert").textContent).toBe("Enter your name.");
    await fill("Luke", "short");
    expect(screen.getByRole("alert").textContent).toBe("Use at least 12 characters.");
    expect(f).not.toHaveBeenCalled();
  });

  it("makes the account and opens the studio", async () => {
    const f = vi.fn(async () => new Response("{}", { status: 200 }));
    vi.stubGlobal("fetch", f);
    show();
    await fill("Luke S.", "a long passphrase here");
    expect(f).toHaveBeenCalledWith(
      "/v1/team-invitations/tok/accept",
      expect.objectContaining({
        body: JSON.stringify({ displayName: "Luke S.", password: "a long passphrase here" }),
      }),
    );
    expect(assign).toHaveBeenCalledWith("/");
  });

  it.each([
    [409, "This address has an account already. Sign in instead."],
    [410, "It was used, withdrawn or has run out. Ask for a new one."],
    [429, "Too many attempts. Try again in a few minutes."],
    [500, "That did not work. Try again."],
  ])("says what went wrong on %i", async (status, text) => {
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => new Response("{}", { status })),
    );
    show();
    await fill("Luke", "a long passphrase here");
    expect(screen.getByRole("alert").textContent).toBe(text);
    expect(assign).not.toHaveBeenCalled();
  });
});
