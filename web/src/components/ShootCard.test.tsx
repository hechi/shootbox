// SPDX-License-Identifier: AGPL-3.0-only
import { createT } from "@/i18n";
import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { Dashboard } from "./Dashboard";
import { ShootCard } from "./ShootCard";
import { Sidebar } from "./Sidebar";

const t = createT("en");
const shoot = {
  id: "s1",
  name: "Summer campaign",
  clientName: "Tatooine Sports",
  mode: "collaboration" as const,
  status: "collaborating",
  assetCount: 1,
  stats: { likes: 1, selected: 0, comments: 2 },
  coverAssetId: "c1",
};

describe("ShootCard", () => {
  it("shows name, client, singular and plural counts, and the cover", () => {
    const { container } = render(<ShootCard t={t} shoot={shoot} />);
    expect(screen.getByRole("heading", { name: "Summer campaign" })).toBeTruthy();
    expect(screen.getByText("Tatooine Sports · 1 file")).toBeTruthy();
    expect(screen.getByText("1 like")).toBeTruthy();
    expect(screen.getByText("2 comments")).toBeTruthy();
    expect(container.querySelector("img")?.getAttribute("src")).toBe(
      "/v1/assets/c1/renditions/thumb",
    );
    expect(screen.getByRole("link").getAttribute("href")).toBe("/shoots/s1");
  });
  it("shows the live dot only for a live shoot", () => {
    const { rerender } = render(<ShootCard t={t} shoot={shoot} />);
    expect(screen.queryByLabelText(t("shoot.live"))).toBeNull();
    rerender(<ShootCard t={t} shoot={{ ...shoot, live: true }} />);
    expect(screen.getByLabelText(t("shoot.live"))).toBeTruthy();
  });
  it("shows a progress bar while uploading", () => {
    render(<ShootCard t={t} shoot={{ ...shoot, stats: { uploadProgress: 0.64 } }} />);
    expect(screen.getByRole("progressbar").getAttribute("aria-valuenow")).toBe("64");
    expect(screen.getByText("Upload in progress, 64%")).toBeTruthy();
  });
});

describe("Dashboard", () => {
  const counts = { all: 2, collaboration: 1, presentation: 1, needsReview: 0 };
  const query = { filter: "all" as const, q: "", limit: 48 };
  it("marks the active filter and shows the counts", () => {
    render(<Dashboard t={t} shoots={[shoot]} counts={counts} query={query} hasMore={false} />);
    expect(screen.getByText("All 2").getAttribute("aria-current")).toBe("true");
    expect(screen.getByText("Needs review 0").getAttribute("aria-current")).toBeNull();
  });
  it("offers more only when there is more", () => {
    const { rerender } = render(
      <Dashboard t={t} shoots={[shoot]} counts={counts} query={query} hasMore={false} />,
    );
    expect(screen.queryByText("Show more shoots")).toBeNull();
    rerender(<Dashboard t={t} shoots={[shoot]} counts={counts} query={query} hasMore />);
    expect(screen.getByText("Show more shoots").getAttribute("href")).toBe("/?limit=96");
  });
  it("tells an empty account from an empty filter", () => {
    const none = { all: 0, collaboration: 0, presentation: 0, needsReview: 0 };
    const { unmount } = render(
      <Dashboard t={t} shoots={[]} counts={none} query={query} hasMore={false} />,
    );
    expect(screen.getByText(t("dashboard.empty.title"))).toBeTruthy();
    unmount();
    render(
      <Dashboard
        t={t}
        shoots={[]}
        counts={counts}
        query={{ ...query, q: "zzz" }}
        hasMore={false}
      />,
    );
    expect(screen.getByText(t("dashboard.none"))).toBeTruthy();
  });
});

describe("Sidebar", () => {
  it("shows the unread count and the quota", () => {
    render(
      <Sidebar
        t={t}
        active="shoots"
        unread={3}
        storage={{ usedBytes: 246e9, quotaBytes: 500e9 }}
      />,
    );
    expect(screen.getByLabelText(t("nav.unread", { count: 3 }))).toBeTruthy();
    expect(screen.getByText("246 GB used")).toBeTruthy();
    expect(
      screen.getByRole("meter", { name: "246 GB of 500 GB" }).getAttribute("aria-valuenow"),
    ).toBe("49");
    expect(screen.getByText("Shoots").closest("a")?.getAttribute("aria-current")).toBe("page");
  });
  it("shows only the used size without a quota", () => {
    render(<Sidebar t={t} active="shoots" storage={{ usedBytes: 2e9 }} />);
    expect(screen.getByText("2 GB used")).toBeTruthy();
  });
});

describe("Sidebar inbox", () => {
  it("links the inbox and shows how many things wait", () => {
    render(<Sidebar t={t} active="inbox" unread={2} inbox={5} />);
    const link = screen.getByRole("link", { name: /Inbox/ });
    expect(link.getAttribute("href")).toBe("/inbox");
    expect(link.getAttribute("aria-current")).toBe("page");
    expect(screen.getByLabelText("5 open").textContent).toBe("5");
    expect(screen.getByLabelText("2 unread").textContent).toBe("2");
  });

  it("shows no number when nothing waits", () => {
    render(<Sidebar t={t} active="shoots" inbox={0} />);
    expect(screen.queryByLabelText(/open/)).toBeNull();
  });
});
