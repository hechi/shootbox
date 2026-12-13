// SPDX-License-Identifier: AGPL-3.0-only
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { teamFixture } from "@/lib/designFixtures";
import { act, fireEvent, render, screen, within } from "@testing-library/react";
import type { ReactNode } from "react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { Team } from "./Team";

vi.mock("next/link", () => ({
  default: ({ href, children, ...rest }: { href: string; children: ReactNode }) => (
    <a href={href} {...rest}>
      {children}
    </a>
  ),
}));

type Call = { url: string; method: string; body: unknown };

function stub(respond: (c: Call) => Response) {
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
      return respond(c);
    }),
  );
  return calls;
}

const json = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { "content-type": "application/json" } });

function show(me: "owner" | "admin" | "collaborator" = "owner") {
  const list = teamFixture.map((m) => (m.isYou ? { ...m, role: me } : m));
  render(
    <I18nProvider locale="en" messages={en}>
      <Team initial={list} />
    </I18nProvider>,
  );
}

afterEach(() => vi.unstubAllGlobals());

const row = (name: string) => screen.getByText(name).closest("li") as HTMLElement;

describe("Team", () => {
  it("shows every person with role and state, and marks the one who asks", () => {
    show();
    expect(row("Han Solo (you)").textContent).toContain("Owner");
    expect(row("Poe D.").textContent).toContain("Active");
    expect(within(row("Finn T.")).getByText("Disabled")).toBeTruthy();
    expect(row("luke@rebels.example").textContent).toContain("invited, runs out 27 Dec 2026");
    expect(within(row("luke@rebels.example")).getByText("Invited")).toBeTruthy();
  });

  it("offers each row only what the person may do", () => {
    show();
    expect(within(row("Han Solo (you)")).queryByRole("button")).toBeNull();
    expect(within(row("Poe D.")).getByRole("button", { name: /Disable/ })).toBeTruthy();
    expect(within(row("Finn T.")).getByRole("button", { name: /Enable/ })).toBeTruthy();
    expect(
      within(row("luke@rebels.example")).getByRole("button", { name: /Withdraw/ }),
    ).toBeTruthy();
  });

  it("lets an admin invite and change collaborators only", () => {
    show("admin");
    expect(screen.getAllByRole("option").map((o) => o.textContent)).toContain("Collaborator");
    expect(screen.queryByRole("option", { name: "Admin" })).toBeNull();
    expect(within(row("Poe D.")).queryByRole("button")).toBeNull();
    expect(within(row("Rey P.")).getByRole("button", { name: /Disable/ })).toBeTruthy();
  });

  it("gives a collaborator the list and nothing to change", () => {
    show("collaborator");
    expect(screen.queryByRole("button", { name: "Send invite" })).toBeNull();
    expect(screen.queryByRole("button", { name: /Disable|Enable|Withdraw/ })).toBeNull();
    expect(screen.getByText("Rey P.")).toBeTruthy();
  });

  it("invites by email and lists the new person", async () => {
    const calls = stub(() =>
      json(
        {
          emailSent: true,
          member: {
            id: "n",
            displayName: "ren@example.org",
            email: "ren@example.org",
            role: "admin",
            status: "invited",
            isYou: false,
          },
        },
        201,
      ),
    );
    show();
    fireEvent.change(screen.getByLabelText("Email address"), {
      target: { value: " ren@example.org " },
    });
    fireEvent.change(screen.getByLabelText("Role"), { target: { value: "admin" } });
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Send invite" }));
    });
    expect(calls).toEqual([
      { url: "/v1/org/members", method: "POST", body: { email: "ren@example.org", role: "admin" } },
    ]);
    expect(screen.getByRole("status").textContent).toBe("Invitation sent to ren@example.org.");
    expect(screen.getByText("ren@example.org")).toBeTruthy();
    expect((screen.getByLabelText("Email address") as HTMLInputElement).value).toBe("");
  });

  it("hands over the link when no mail went out", async () => {
    stub(() =>
      json(
        {
          emailSent: false,
          acceptUrl: "http://api:8080/join/abcdefghijklmnop",
          member: {
            id: "n",
            displayName: "ren@example.org",
            email: "ren@example.org",
            role: "collaborator",
            status: "invited",
            isYou: false,
          },
        },
        201,
      ),
    );
    show();
    fireEvent.change(screen.getByLabelText("Email address"), {
      target: { value: "ren@example.org" },
    });
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Send invite" }));
    });
    expect(screen.getByRole("status").textContent).toContain(
      "No email went out. Send this link to ren@example.org yourself:",
    );
    expect(screen.getByText(`${window.location.origin}/join/abcdefghijklmnop`)).toBeTruthy();
  });

  it.each([
    [409, "team.email_taken", "This address has an account already."],
    [409, "team.invited", "This address has an invitation already."],
    [403, undefined, "You may not do that."],
    [500, undefined, "That did not work. Try again."],
  ])("says why an invitation was refused (%i %s)", async (status, code, text) => {
    stub(() => json({ code }, status));
    show();
    fireEvent.change(screen.getByLabelText("Email address"), {
      target: { value: "ren@example.org" },
    });
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Send invite" }));
    });
    expect(screen.getByRole("alert").textContent).toBe(text);
  });

  it("changes a role, disables and enables", async () => {
    const calls = stub((c) => {
      const body = c.body as { role?: string; disabled?: boolean };
      const base = teamFixture.find((m) => m.id === c.url.split("/").pop())!;
      return json({
        ...base,
        ...(body.role ? { role: body.role } : {}),
        ...("disabled" in body ? { status: body.disabled ? "disabled" : "active" } : {}),
      });
    });
    show();
    await act(async () => {
      fireEvent.change(screen.getByLabelText("Role: Rey P."), { target: { value: "admin" } });
    });
    await act(async () => {
      fireEvent.click(within(row("Poe D.")).getByRole("button", { name: /Disable/ }));
    });
    await act(async () => {
      fireEvent.click(within(row("Finn T.")).getByRole("button", { name: /Enable/ }));
    });
    expect(calls).toEqual([
      { url: "/v1/org/members/t3", method: "PATCH", body: { role: "admin" } },
      { url: "/v1/org/members/t2", method: "PATCH", body: { disabled: true } },
      { url: "/v1/org/members/t4", method: "PATCH", body: { disabled: false } },
    ]);
    expect(within(row("Poe D.")).getByText("Disabled")).toBeTruthy();
    expect(within(row("Finn T.")).getByText("Active")).toBeTruthy();
    expect((screen.getByLabelText("Role: Rey P.") as HTMLSelectElement).value).toBe("admin");
  });

  it("withdraws an invitation and takes it off the list", async () => {
    const calls = stub(() => new Response(null, { status: 204 }));
    show();
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: /Withdraw/ }));
    });
    expect(calls).toEqual([{ url: "/v1/org/members/t5", method: "DELETE", body: undefined }]);
    expect(screen.queryByText("luke@rebels.example")).toBeNull();
  });

  it("drops the hand-over link of an invitation that is withdrawn", async () => {
    stub((c) =>
      c.method === "POST"
        ? json(
            {
              emailSent: false,
              acceptUrl: "http://api/join/abcdefghijklmnop",
              member: {
                id: "n",
                displayName: "ren@example.org",
                email: "ren@example.org",
                role: "collaborator",
                status: "invited",
                isYou: false,
              },
            },
            201,
          )
        : new Response(null, { status: 204 }),
    );
    show();
    fireEvent.change(screen.getByLabelText("Email address"), {
      target: { value: "ren@example.org" },
    });
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Send invite" }));
    });
    expect(screen.getByRole("status")).toBeTruthy();
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Withdraw: ren@example.org" }));
    });
    expect(screen.queryByRole("status")).toBeNull();
  });

  it("says when a change is refused and leaves the row as it was", async () => {
    stub(() => json({}, 403));
    show();
    await act(async () => {
      fireEvent.click(within(row("Poe D.")).getByRole("button", { name: /Disable/ }));
    });
    expect(screen.getByRole("alert").textContent).toBe("You may not do that.");
    expect(within(row("Poe D.")).getByText("Active")).toBeTruthy();
  });
});
