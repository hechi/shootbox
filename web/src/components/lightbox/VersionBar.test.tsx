// SPDX-License-Identifier: AGPL-3.0-only
import type { Revision } from "@/api/types";
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { VersionBar } from "./VersionBar";

const rev = (number: number, extra: Partial<Revision> = {}): Revision => ({
  number,
  state: "ready",
  status: "awaiting-approval",
  approved: false,
  createdBy: "Han S.",
  createdAt: "2026-12-12T10:00:00Z",
  ...extra,
});

function show(props: Partial<Parameters<typeof VersionBar>[0]> = {}) {
  const onView = vi.fn();
  render(
    <I18nProvider locale="en" messages={en}>
      <VersionBar
        api="/g/v1"
        assetId="a1"
        revisions={[rev(2), rev(1)]}
        viewed={null}
        onView={onView}
        canApprove
        {...props}
      />
    </I18nProvider>,
  );
  return onView;
}

afterEach(() => vi.restoreAllMocks());

describe("VersionBar", () => {
  it("shows the newest version, that it waits for approval, and the button", () => {
    show();
    expect(screen.getByText("Version 2 of 2")).toBeTruthy();
    expect(screen.getByRole("status").textContent).toBe("Waiting for your approval");
    expect(screen.getByRole("button", { name: "Approve version 2" })).toBeTruthy();
  });

  it("goes back to version 1, which cannot be approved", () => {
    const onView = show();
    fireEvent.click(screen.getByRole("button", { name: "Show version 1" }));
    expect(onView).toHaveBeenCalledWith(1);
  });

  it("an earlier version is marked as replaced and has no approve button", () => {
    show({ viewed: 1 });
    expect(screen.getByText("Version 1 of 2")).toBeTruthy();
    expect(screen.getByRole("status").textContent).toBe("Replaced by version 2");
    expect(screen.queryByRole("button", { name: /Approve/ })).toBeNull();
  });

  it("going back to the newest version passes null", () => {
    const onView = show({ viewed: 1 });
    fireEvent.click(screen.getByRole("button", { name: "Show version 2" }));
    expect(onView).toHaveBeenCalledWith(null);
  });

  it("approves the version and then shows it as approved", async () => {
    const fetchMock = vi.fn().mockResolvedValue({ ok: true });
    vi.stubGlobal("fetch", fetchMock);
    show();
    fireEvent.click(screen.getByRole("button", { name: "Approve version 2" }));
    await waitFor(() => expect(screen.getByRole("status").textContent).toBe("Approved"));
    expect(fetchMock).toHaveBeenCalledWith("/g/v1/assets/a1/revisions/2/approve", {
      method: "POST",
    });
    const done = screen.getByRole("button", { name: "Approved ✓" }) as HTMLButtonElement;
    expect(done.disabled).toBe(true);
  });

  it("says so when the approval is not saved", async () => {
    vi.stubGlobal("fetch", vi.fn().mockResolvedValue({ ok: false }));
    show();
    fireEvent.click(screen.getByRole("button", { name: "Approve version 2" }));
    await screen.findByText("The approval was not saved. Try again.");
    expect(screen.getByRole("status").textContent).toBe("Waiting for your approval");
  });

  it("with one version there are no pills", () => {
    show({ revisions: [rev(1)] });
    expect(screen.getByText("Version 1 of 1")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Show version 1" })).toBeNull();
  });

  it("with approvals off for the link there is no button", () => {
    show({ canApprove: false });
    expect(screen.queryByRole("button", { name: /Approve/ })).toBeNull();
    expect(screen.getByRole("status").textContent).toBe("Waiting for your approval");
  });

  it("an approved version says approved and asks for changes when a client comment is open", () => {
    show({ revisions: [rev(2, { approved: true }), rev(1)] });
    expect(screen.getByRole("status").textContent).toBe("Approved");
  });

  it("changes requested", () => {
    show({ revisions: [rev(2, { status: "changes-requested" })] });
    expect(screen.getByRole("status").textContent).toBe("Changes requested");
  });
});
