// SPDX-License-Identifier: AGPL-3.0-only
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { act, cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { GuestMenu } from "./GuestMenu";

const refresh = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ refresh, replace: vi.fn() }) }));

const people = [
  { name: "Leia O.", current: true },
  { name: "Luke S.", current: false },
];
const show = (props: Partial<Parameters<typeof GuestMenu>[0]> = {}) =>
  render(
    <I18nProvider locale="en" messages={en}>
      <GuestMenu token="tok" people={people} {...props} />
    </I18nProvider>,
  );

type Call = { url: string; body: unknown };
function stub(status = 200) {
  const calls: Call[] = [];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string, init?: RequestInit) => {
      calls.push({ url, body: JSON.parse(String(init?.body ?? "{}")) });
      return new Response("{}", { status });
    }),
  );
  return calls;
}

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  refresh.mockReset();
});

describe("GuestMenu", () => {
  it("opens from the name, lists the people of this browser and closes with Escape", () => {
    show();
    const chip = screen.getByRole("button", { name: "Leia O.: who is reviewing" });
    expect(chip.getAttribute("aria-expanded")).toBe("false");
    fireEvent.click(chip);
    expect(chip.getAttribute("aria-expanded")).toBe("true");
    expect(screen.getByText("Reviewing on this browser")).toBeTruthy();
    expect(screen.getByRole("button", { name: /Leia O\./, current: true })).toBeTruthy();
    expect(screen.getByRole("link", { name: /Someone else/ }).getAttribute("href")).toBe(
      "/s/tok?join=1",
    );
    fireEvent.keyDown(document, { key: "Escape" });
    expect(screen.queryByText("Reviewing on this browser")).toBeNull();
    expect(document.activeElement).toBe(chip);
  });

  it("lists the person in use first, whatever their place, and still switches by the stored place", async () => {
    const calls = stub();
    const stored = [
      { name: "Luke S.", current: false },
      { name: "Han S.", current: false },
      { name: "Leia O.", current: true },
    ];
    show({ people: stored });
    fireEvent.click(screen.getByRole("button", { name: /who is reviewing/ }));
    const names = within(screen.getByRole("list"))
      .getAllByRole("listitem")
      .map((li) => li.textContent);
    // the others keep their order, "Someone else" stays last
    expect(names.map((n) => n?.replace(/^[A-Z+]/, "").replace("✓", ""))).toEqual([
      "Leia O.",
      "Luke S.",
      "Han S.",
      "Someone else",
    ]);
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: /Han S\./ }));
    });
    expect(calls).toEqual([{ url: "/s/tok/people/switch", body: { index: 1 } }]);
  });

  it("switches to another person, and says so when their session has ended", async () => {
    const calls = stub();
    show();
    fireEvent.click(screen.getByRole("button", { name: /who is reviewing/ }));
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: /Luke S\./ }));
    });
    expect(calls).toEqual([{ url: "/s/tok/people/switch", body: { index: 1 } }]);
    expect(refresh).toHaveBeenCalled();

    stub(410);
    fireEvent.click(screen.getByRole("button", { name: /who is reviewing/ }));
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: /Luke S\./ }));
    });
    expect(screen.getByRole("alert").textContent).toBe(
      "That person can no longer review on this browser.",
    );
  });

  it("changes the name, and refuses an empty one", async () => {
    const calls = stub();
    show();
    fireEvent.click(screen.getByRole("button", { name: /who is reviewing/ }));
    fireEvent.click(screen.getByRole("button", { name: "Change my name" }));
    const field = screen.getByLabelText("Your name") as HTMLInputElement;
    expect(field.value).toBe("Leia O.");
    fireEvent.change(field, { target: { value: "  " } });
    fireEvent.click(screen.getByRole("button", { name: "Save" }));
    expect(screen.getByRole("alert").textContent).toBe("Enter a name of up to 80 characters.");
    expect(calls).toEqual([]);
    fireEvent.change(field, { target: { value: " Leia Organa " } });
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Save" }));
    });
    expect(calls).toEqual([{ url: "/s/tok/people/rename", body: { displayName: "Leia Organa" } }]);
    expect(refresh).toHaveBeenCalled();
  });

  it("asks before this browser forgets the person, with Cancel in focus", async () => {
    const calls = stub();
    show();
    fireEvent.click(screen.getByRole("button", { name: /who is reviewing/ }));
    fireEvent.click(screen.getByRole("button", { name: "Leave on this browser…" }));
    const question = screen.getByRole("alertdialog", { name: "Remove Leia O. from this browser?" });
    expect(within(question).getByText(/stay with the photographer/)).toBeTruthy();
    expect(document.activeElement).toBe(within(question).getByRole("button", { name: "Cancel" }));
    await act(async () => {
      fireEvent.click(within(question).getByRole("button", { name: "Remove" }));
    });
    expect(calls).toEqual([{ url: "/s/tok/people/leave", body: {} }]);
    expect(refresh).toHaveBeenCalled();
  });
});
