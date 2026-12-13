// SPDX-License-Identifier: AGPL-3.0-only
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { act, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { AutoJoin } from "./AutoJoin";

const refresh = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ refresh }) }));

function show() {
  render(
    <I18nProvider locale="en" messages={en}>
      <AutoJoin token="tok" fallback={<p>Give your name</p>} />
    </I18nProvider>,
  );
}

afterEach(() => {
  vi.unstubAllGlobals();
  refresh.mockReset();
});

describe("AutoJoin", () => {
  it("opens the session of the account and reloads into the gallery", async () => {
    const f = vi.fn<(url: string, init?: RequestInit) => Promise<Response>>(
      async () => new Response("{}", { status: 200 }),
    );
    vi.stubGlobal("fetch", f);
    await act(async () => show());
    expect(f.mock.calls[0]![0]).toBe("/s/tok/session");
    expect(f.mock.calls[0]![1]?.method).toBe("POST");
    expect(refresh).toHaveBeenCalled();
    expect(screen.getByRole("status").textContent).toBe("Opening the gallery…");
  });

  it("asks for a name when the session cannot be made", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => new Response("{}", { status: 401 })),
    );
    await act(async () => show());
    expect(screen.getByText("Give your name")).toBeTruthy();
    expect(refresh).not.toHaveBeenCalled();
  });

  it("asks for a name when the server cannot be reached", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => Promise.reject(new Error("offline"))),
    );
    await act(async () => show());
    expect(screen.getByText("Give your name")).toBeTruthy();
  });
});
