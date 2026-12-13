// SPDX-License-Identifier: AGPL-3.0-only
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { act, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { PreviewBar } from "./PreviewBar";

const push = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ push }) }));

afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
});

describe("PreviewBar", () => {
  it("says which look is shown and that nothing is saved or sent", () => {
    render(
      <I18nProvider locale="en" messages={en}>
        <PreviewBar theme="maritime" accent="#4DB8FF" />
      </I18nProvider>,
    );
    expect(screen.getByRole("region", { name: "Preview" })).toHaveTextContent(
      "This is how clients see a gallery with Maritime and #4DB8FF. Sample photos. Nothing is saved or sent.",
    );
  });

  it("closes the tab", () => {
    vi.useFakeTimers();
    const close = vi.spyOn(window, "close").mockImplementation(() => {});
    render(
      <I18nProvider locale="en" messages={en}>
        <PreviewBar theme="dark" accent="#FFD84D" />
      </I18nProvider>,
    );
    fireEvent.click(screen.getByRole("button", { name: "Close preview" }));
    expect(close).toHaveBeenCalled();
    act(() => vi.advanceTimersByTime(200)); // a tab that could not close goes back to the page
    expect(push).toHaveBeenCalledWith("/settings/appearance");
  });
});
