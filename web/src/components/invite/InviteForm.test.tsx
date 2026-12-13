// SPDX-License-Identifier: AGPL-3.0-only
import type { InvitationInfo } from "@/api/types";
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { act, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { InviteForm } from "./InviteForm";

const info: InvitationInfo = {
  shootName: "Summer campaign",
  studioName: "Han Solo",
  role: "client",
  email: "pat@example.org",
  invitedBy: "Han Solo",
  accountExists: false,
};

type Call = { url: string; body: unknown };
const assign = vi.fn();

function stub(responses: Record<string, Response>) {
  const calls: Call[] = [];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string, init?: RequestInit) => {
      calls.push({ url, body: init?.body ? JSON.parse(String(init.body)) : undefined });
      return responses[url] ?? new Response("{}", { status: 404 });
    }),
  );
  return calls;
}

function show(over: Partial<InvitationInfo> = {}, signedInAs: string | null = null) {
  render(
    <I18nProvider locale="en" messages={en}>
      <InviteForm token="tok" info={{ ...info, ...over }} signedInAs={signedInAs} />
    </I18nProvider>,
  );
}

const fill = (label: string, value: string) =>
  fireEvent.change(screen.getByLabelText(label), { target: { value } });
const submit = () =>
  act(async () =>
    fireEvent.click(screen.getByRole("button", { name: /Create account|Sign in and join|Join/ })),
  );
const accepted = (over: object = {}) =>
  new Response(
    JSON.stringify({
      user: { id: "u", email: "pat@example.org", displayName: "Pat", role: "client" },
      shootId: "s1",
      shareUrl: "https://pics.example.com/s/gal123",
      ...over,
    }),
    { status: 200 },
  );

beforeEach(() => {
  vi.stubGlobal("location", { assign });
});

afterEach(() => {
  vi.unstubAllGlobals();
  assign.mockReset();
});

describe("InviteForm", () => {
  it("asks a new client for a name and a password, and leads to the gallery", async () => {
    const calls = stub({ "/v1/invitations/tok/accept": accepted() });
    show();
    expect(screen.getByRole("heading", { name: "Summer campaign" })).toBeTruthy();
    expect(
      screen.getByText("Han Solo invited you to review this shoot. Make your account to join."),
    ).toBeTruthy();
    expect(screen.getByText("You sign in with pat@example.org.")).toBeTruthy();
    fill("Your name", "Pat Q.");
    fill("Password, 12 characters or more", "a long passphrase here");
    await submit();
    expect(calls).toEqual([
      {
        url: "/v1/invitations/tok/accept",
        body: { displayName: "Pat Q.", password: "a long passphrase here" },
      },
    ]);
    expect(assign).toHaveBeenCalledWith("/s/gal123");
  });

  it("says what is missing before it asks the server", async () => {
    const calls = stub({});
    show();
    fill("Your name", "  ");
    fill("Password, 12 characters or more", "a long passphrase here");
    await submit();
    expect(screen.getByRole("alert").textContent).toBe("Enter your name.");
    fill("Your name", "Pat");
    fill("Password, 12 characters or more", "short");
    await submit();
    expect(screen.getByRole("alert").textContent).toBe("Use at least 12 characters.");
    expect(calls).toHaveLength(0);
  });

  it("leads a collaborator to the shoot and words the invitation for work", async () => {
    stub({ "/v1/invitations/tok/accept": accepted() });
    show({ role: "collaborator" });
    expect(
      screen.getByText("Han Solo invited you to work on this shoot. Make your account to join."),
    ).toBeTruthy();
    fill("Your name", "Ren K.");
    fill("Password, 12 characters or more", "a long passphrase here");
    await submit();
    expect(assign).toHaveBeenCalledWith("/shoots/s1");
  });

  it("tells a refusal of the server", async () => {
    stub({ "/v1/invitations/tok/accept": new Response("{}", { status: 410 }) });
    show();
    fill("Your name", "Pat");
    fill("Password, 12 characters or more", "a long passphrase here");
    await submit();
    expect(screen.getByRole("alert").textContent).toBe("That did not work. Try again.");
    expect(assign).not.toHaveBeenCalled();
  });

  it("signs in with the password of an account that exists, then joins", async () => {
    const calls = stub({
      "/v1/auth/login": new Response("{}", { status: 200 }),
      "/v1/invitations/tok/accept": accepted(),
    });
    show({ accountExists: true });
    expect(screen.queryByLabelText("Your name")).toBeNull();
    expect(
      screen.getByText("Han Solo invited you to this shoot. Sign in with pat@example.org to join."),
    ).toBeTruthy();
    fill("Your password", "my passphrase");
    await submit();
    expect(calls.map((c) => c.url)).toEqual(["/v1/auth/login", "/v1/invitations/tok/accept"]);
    expect(calls[0]!.body).toEqual({ email: "pat@example.org", password: "my passphrase" });
    expect(calls[1]!.body).toEqual({});
    expect(assign).toHaveBeenCalledWith("/s/gal123");
  });

  it("does not join when the password is wrong", async () => {
    const calls = stub({ "/v1/auth/login": new Response("{}", { status: 401 }) });
    show({ accountExists: true });
    fill("Your password", "wrong");
    await submit();
    expect(screen.getByRole("alert").textContent).toBe("The email or the password is not right.");
    expect(calls).toHaveLength(1);
  });

  it("only asks to join when the right account is signed in already", async () => {
    const calls = stub({ "/v1/invitations/tok/accept": accepted() });
    show({ accountExists: true }, "Pat@Example.org");
    expect(screen.queryByLabelText("Your password")).toBeNull();
    expect(
      screen.getByText("Han Solo invited you to this shoot. You are signed in as pat@example.org."),
    ).toBeTruthy();
    await submit();
    expect(calls.map((c) => c.url)).toEqual(["/v1/invitations/tok/accept"]);
  });
});
