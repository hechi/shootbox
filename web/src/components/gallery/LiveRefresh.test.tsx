// SPDX-License-Identifier: AGPL-3.0-only
import { render } from "@testing-library/react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { LiveRefresh } from "./LiveRefresh";

const refresh = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ refresh }) }));

class FakeSource {
  static all: FakeSource[] = [];
  listeners = new Map<string, () => void>();
  closed = false;
  constructor(public url: string) {
    FakeSource.all.push(this);
  }
  addEventListener(type: string, fn: () => void) {
    this.listeners.set(type, fn);
  }
  close() {
    this.closed = true;
  }
  emit(type: string) {
    this.listeners.get(type)?.();
  }
}

beforeEach(() => {
  vi.useFakeTimers();
  refresh.mockReset();
  FakeSource.all = [];
  vi.stubGlobal("EventSource", FakeSource);
});
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe("LiveRefresh", () => {
  it("listens to the team's stream by default, and to the guest stream on a share link", () => {
    render(<LiveRefresh shootId="s1" />);
    render(<LiveRefresh shootId="s2" base="/g/v1" />);
    expect(FakeSource.all.map((s) => s.url)).toEqual([
      "/v1/shoots/s1/events",
      "/g/v1/shoots/s2/events",
    ]);
  });

  it("loads the page again once for a burst of news, and not for other news", () => {
    render(<LiveRefresh shootId="s1" base="/g/v1" delayMs={500} />);
    const source = FakeSource.all[0]!;
    source.emit("revision.created");
    source.emit("revision.created");
    source.emit("asset.processed");
    expect(refresh).not.toHaveBeenCalled();
    vi.advanceTimersByTime(500);
    expect(refresh).toHaveBeenCalledTimes(1);
    expect(source.listeners.has("something.else")).toBe(false);
  });

  it("closes the stream when the page goes", () => {
    const { unmount } = render(<LiveRefresh shootId="s1" />);
    unmount();
    expect(FakeSource.all[0]!.closed).toBe(true);
  });
});
