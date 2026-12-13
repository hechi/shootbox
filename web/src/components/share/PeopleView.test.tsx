// SPDX-License-Identifier: AGPL-3.0-only
import type { InviteResult, Member, ShareLink } from "@/api/types";
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { peopleFixture, shareFixture } from "@/lib/designFixtures";
import { act, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { PeopleView } from "./PeopleView";

type Call = { url: string; method: string; body: unknown };

function stub(handlers: Record<string, () => Response>) {
  const calls: Call[] = [];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string, init?: RequestInit) => {
      const method = init?.method ?? "GET";
      calls.push({ url, method, body: init?.body ? JSON.parse(String(init.body)) : undefined });
      const hit = handlers[`${method} ${url}`];
      return hit ? hit() : new Response("{}", { status: 404 });
    }),
  );
  return calls;
}

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status });

function show(props: Partial<Parameters<typeof PeopleView>[0]> = {}) {
  const fns = {
    onCopy: vi.fn(),
    onMake: vi.fn(),
    onSwitchTool: vi.fn(),
    onRegister: vi.fn(),
    onLinkSettings: vi.fn(),
    onDone: vi.fn(),
    onChanged: vi.fn(),
    onLinkMayHaveChanged: vi.fn(),
  };
  render(
    <I18nProvider locale="en" messages={en}>
      <PeopleView
        shootId="s1"
        link={shareFixture.link as ShareLink}
        shootTools={{}}
        copied={false}
        preset={peopleFixture}
        {...fns}
        {...props}
      />
    </I18nProvider>,
  );
  return fns;
}

const invited = (over: Partial<Member> = {}): Member => ({
  id: "i1",
  kind: "invited",
  role: "client",
  displayName: "pat@example.org",
  email: "pat@example.org",
  isGuest: false,
  isYou: false,
  hasAccount: false,
  expiresAt: "2027-01-30T00:00:00Z",
  ...over,
});

afterEach(() => vi.unstubAllGlobals());

describe("PeopleView", () => {
  it("lists the team, the people with accounts and the guests, as the screen does", () => {
    show();
    const rows = screen.getAllByRole("listitem");
    expect(rows).toHaveLength(4);
    expect(rows[0]!.textContent).toContain("Han Solo (you)");
    expect(rows[0]!.textContent).toContain("Owner");
    expect(rows[1]!.textContent).toContain("Rey P.");
    expect(rows[1]!.textContent).toContain("Collaborator");
    expect(rows[2]!.textContent).toContain("leia@alderaan.example");
    expect(rows[2]!.textContent).toContain("(account)");
    expect(rows[3]!.textContent).toContain("guest via link, no account");
    expect(within(rows[3]!).getByRole("button", { name: "Create account?" })).toBeTruthy();
    // the team's role is text; the others can be changed
    expect(within(rows[0]!).queryByRole("combobox")).toBeNull();
    expect(within(rows[2]!).getByRole("combobox")).toBeTruthy();
  });

  it("loads the people when none are given, and says when that fails", async () => {
    stub({ "GET /v1/shoots/s1/members": () => json({ items: [peopleFixture[0]] }) });
    show({ preset: undefined });
    expect(await screen.findByText("Han Solo (you)")).toBeTruthy();
    vi.unstubAllGlobals();
    stub({ "GET /v1/shoots/s1/members": () => new Response("{}", { status: 500 }) });
    show({ preset: undefined });
    expect((await screen.findByRole("alert")).textContent).toBe(
      "The people could not be loaded. Try again.",
    );
  });

  it("sends an invitation and says it went by email", async () => {
    const made: InviteResult = { member: invited(), emailSent: true };
    const calls = stub({ "POST /v1/shoots/s1/members": () => json(made, 201) });
    const fns = show();
    fireEvent.change(screen.getByLabelText("Email address"), {
      target: { value: "pat@example.org" },
    });
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Send invite" })));
    expect(calls[0]).toEqual({
      url: "/v1/shoots/s1/members",
      method: "POST",
      body: { email: "pat@example.org", role: "client" },
    });
    expect(screen.getByRole("status").textContent).toBe("Invitation sent to pat@example.org.");
    expect(screen.getAllByRole("listitem")).toHaveLength(5);
    expect(screen.getByText("invited, runs out 30 Jan 2027")).toBeTruthy();
    expect((screen.getByLabelText("Email address") as HTMLInputElement).value).toBe("");
    expect(fns.onChanged).toHaveBeenCalled();
    expect(fns.onLinkMayHaveChanged).toHaveBeenCalled();
  });

  it("shows the address to send by hand when no mail went out", async () => {
    const made: InviteResult = {
      member: invited({ role: "collaborator" }),
      emailSent: false,
      acceptUrl: "http://127.0.0.1:8080/invite/abc",
    };
    const calls = stub({ "POST /v1/shoots/s1/members": () => json(made, 201) });
    const writeText = vi.fn(async () => {});
    Object.defineProperty(navigator, "clipboard", { value: { writeText }, configurable: true });
    const fns = show();
    fireEvent.change(screen.getByLabelText("Role"), { target: { value: "collaborator" } });
    fireEvent.change(screen.getByLabelText("Email address"), {
      target: { value: "pat@example.org" },
    });
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Send invite" })));
    expect((calls[0]!.body as { role: string }).role).toBe("collaborator");
    const note = screen.getByRole("status");
    expect(note.textContent).toContain(
      "No email went out. Send this link to pat@example.org yourself:",
    );
    expect(note.textContent).toContain(`${window.location.origin}/invite/abc`);
    await act(async () => fireEvent.click(within(note).getByRole("button", { name: "Copy" })));
    expect(writeText).toHaveBeenCalledWith(`${window.location.origin}/invite/abc`);
    // a collaborator needs no link of the gallery
    expect(fns.onLinkMayHaveChanged).not.toHaveBeenCalled();
  });

  it("tells why an invitation was refused", async () => {
    const refuse = (code: string) => () => json({ code, status: 409 }, 409);
    for (const [code, text] of [
      ["member.is_team", "This person is on your team and sees every shoot."],
      ["member.exists", "This person is on the shoot already."],
      ["member.invited", "This address has an invitation already."],
      ["member.email.invalid", "Enter a valid email address."],
      ["something.else", "That did not work. Try again."],
    ] as const) {
      stub({ "POST /v1/shoots/s1/members": refuse(code) });
      const { unmount } = renderTree();
      fireEvent.change(screen.getByLabelText("Email address"), {
        target: { value: "a@example.org" },
      });
      await act(async () => fireEvent.click(screen.getByRole("button", { name: "Send invite" })));
      expect(screen.getByRole("alert").textContent).toBe(text);
      unmount();
    }
  });

  it("invites a guest to make an account: the role is the client's and the guest is named", async () => {
    const calls = stub({
      "POST /v1/shoots/s1/members": () =>
        json(
          {
            member: invited({ displayName: "lando@example.org", email: "lando@example.org" }),
            emailSent: true,
          },
          201,
        ),
    });
    show();
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Create account?" })));
    expect((screen.getByLabelText("Email address") as HTMLInputElement).placeholder).toBe(
      "Email address of Lando C.",
    );
    expect((screen.getByLabelText("Role") as HTMLSelectElement).disabled).toBe(true);
    fireEvent.change(screen.getByLabelText("Email address"), {
      target: { value: "lando@example.org" },
    });
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Send invite" })));
    expect(calls[0]!.body).toEqual({ email: "lando@example.org", role: "client", guestId: "g1" });
    // the guest row gives way to the invitation
    expect(screen.queryByText("guest via link, no account")).toBeNull();
    expect(screen.getAllByRole("listitem")).toHaveLength(4);
  });

  it("can drop the thought of an account for a guest", async () => {
    show();
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Create account?" })));
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Cancel" })));
    expect((screen.getByLabelText("Email address") as HTMLInputElement).placeholder).toBe(
      "Email address",
    );
    expect((screen.getByLabelText("Role") as HTMLSelectElement).disabled).toBe(false);
  });

  it("changes a role, and removes a person", async () => {
    const calls = stub({
      "PATCH /v1/shoots/s1/members/u3": () => json({ ...peopleFixture[2], role: "collaborator" }),
      "DELETE /v1/shoots/s1/members/g1": () => new Response(null, { status: 204 }),
    });
    const fns = show();
    await act(async () =>
      fireEvent.change(screen.getByLabelText("Role: Leia O."), {
        target: { value: "collaborator" },
      }),
    );
    expect(calls[0]).toEqual({
      url: "/v1/shoots/s1/members/u3",
      method: "PATCH",
      body: { role: "collaborator" },
    });
    expect((screen.getByLabelText("Role: Leia O.") as HTMLSelectElement).value).toBe(
      "collaborator",
    );
    await act(async () =>
      fireEvent.change(screen.getByLabelText("Role: Lando C."), { target: { value: "remove" } }),
    );
    expect(calls[1]).toEqual({
      url: "/v1/shoots/s1/members/g1",
      method: "DELETE",
      body: undefined,
    });
    expect(screen.queryByText("Lando C.")).toBeNull();
    expect(fns.onChanged).toHaveBeenCalledTimes(2);
  });

  it("withdraws an invitation and says so when a change fails", async () => {
    stub({ "DELETE /v1/shoots/s1/members/i1": () => new Response("{}", { status: 500 }) });
    show({ preset: [...peopleFixture, invited()] });
    const select = screen.getByLabelText("Role: pat@example.org") as HTMLSelectElement;
    expect([...select.options].map((o) => o.textContent)).toEqual([
      "Collaborator",
      "Client",
      "Withdraw invitation",
    ]);
    await act(async () => fireEvent.change(select, { target: { value: "withdraw" } }));
    expect(screen.getByRole("alert").textContent).toBe("That did not work. Try again.");
    expect(screen.getByLabelText("Role: pat@example.org")).toBeTruthy();
  });

  it("shows what the link allows, and switches the tools and the guests' accounts", async () => {
    const fns = show();
    expect(screen.getByText("30 Jan 2027")).toBeTruthy();
    expect(screen.getByText("••••••••")).toBeTruthy();
    const tool = (name: string) => screen.getByRole("switch", { name }) as HTMLInputElement;
    expect(tool("Stars and color labels").checked).toBe(true);
    expect(tool("Hearts and comments").checked).toBe(true);
    expect(tool("Region annotations").checked).toBe(true);
    expect(tool("Downloads").checked).toBe(false);
    fireEvent.click(tool("Downloads"));
    expect(fns.onSwitchTool).toHaveBeenCalledWith(
      expect.objectContaining({ key: "downloads" }),
      true,
    );
    fireEvent.click(tool("Guests may create an account"));
    expect(fns.onRegister).toHaveBeenCalledWith(true);
    fireEvent.click(screen.getByRole("button", { name: "Link settings" }));
    expect(fns.onLinkSettings).toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "Copy link" }));
    expect(fns.onCopy).toHaveBeenCalled();
    fireEvent.click(screen.getByRole("button", { name: "Done" }));
    expect(fns.onDone).toHaveBeenCalled();
  });

  it("offers to make a link when there is none, and keeps the switches off", () => {
    const fns = show({ link: null });
    expect((screen.getByRole("switch", { name: "Downloads" }) as HTMLInputElement).disabled).toBe(
      true,
    );
    expect(screen.queryByRole("button", { name: "Copy link" })).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: "Make a link" }));
    expect(fns.onMake).toHaveBeenCalled();
  });
});

/** Renders the view again without the helper's cleanup, for a loop of refusals. */
function renderTree() {
  return render(
    <I18nProvider locale="en" messages={en}>
      <PeopleView
        shootId="s1"
        link={shareFixture.link as ShareLink}
        shootTools={{}}
        copied={false}
        preset={peopleFixture}
        onCopy={() => {}}
        onMake={() => {}}
        onSwitchTool={() => {}}
        onRegister={() => {}}
        onLinkSettings={() => {}}
        onDone={() => {}}
        onChanged={() => {}}
        onLinkMayHaveChanged={() => {}}
      />
    </I18nProvider>,
  );
}
