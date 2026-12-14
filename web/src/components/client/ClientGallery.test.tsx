// SPDX-License-Identifier: AGPL-3.0-only
import type { Asset } from "@/api/types";
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { act, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { ClientGallery } from "./ClientGallery";
import { GuestJoin } from "./GuestJoin";

const refresh = vi.fn();
const push = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ refresh, push, replace: vi.fn() }) }));

const asset = (i: number, review: Asset["review"] = {}): Asset => ({
  id: `a${i}`,
  shootId: "s",
  kind: "photo",
  filename: `IMG_${i}.jpg`,
  state: "ready",
  createdAt: "2026-12-12T10:00:00Z",
  review,
});

const page = {
  items: [asset(1, { stars: 0, labels: [], likes: 0 }), asset(2, { labels: ["green"], likes: 1 })],
  counts: {
    all: 2,
    starsFourUp: 0,
    labels: { green: 1 },
    flags: {},
    liked: 1,
    withComments: 0,
    video: 0,
    marked: 1,
  },
};

function show(tools = {}, data = page) {
  return render(
    <I18nProvider locale="en" messages={en}>
      <ClientGallery
        token="tok"
        shootId="s"
        studioName="Rebel Photo"
        tools={tools}
        filter={{ kind: "all" }}
        page={data}
        apiQuery="sort=name"
      />
    </I18nProvider>,
  );
}

const fetchMock = (ok = true) => {
  const f = vi.fn(async () => new Response("{}", { status: ok ? 200 : 500 }));
  vi.stubGlobal("fetch", f);
  return f;
};

afterEach(() => {
  vi.unstubAllGlobals();
  refresh.mockReset();
  push.mockReset();
});

describe("ClientGallery", () => {
  it("shows the pills with the client's counts and the selected number", () => {
    show();
    expect(screen.getByRole("link", { name: "All 2" }).getAttribute("aria-current")).toBe("true");
    expect(screen.getByRole("link", { name: "★ 4+ 0" }).getAttribute("href")).toBe(
      "/s/tok?f=stars",
    );
    expect(screen.getByRole("link", { name: "♥ Liked" }).getAttribute("href")).toBe(
      "/s/tok?f=liked",
    );
    expect(screen.getByText("1 selected")).toBeTruthy();
    expect(screen.getByRole("group", { name: "IMG_2.jpg, green, Heart" })).toBeTruthy();
  });

  it("saves a mark at once and counts the photo as selected", async () => {
    const f = fetchMock();
    show();
    const tile = screen.getByRole("group", { name: "IMG_1.jpg" });
    await act(async () =>
      fireEvent.click(within(tile).getByRole("button", { name: "4 of 5 stars" })),
    );
    expect(f).toHaveBeenCalledWith(
      "/g/v1/assets/a1/rating",
      expect.objectContaining({ method: "PUT", body: '{"stars":4}' }),
    );
    expect(screen.getByText("2 selected")).toBeTruthy();
    expect(screen.getByRole("link", { name: "★ 4+ 1" })).toBeTruthy();
    // the same star again clears the rating
    await act(async () =>
      fireEvent.click(within(tile).getByRole("button", { name: "Clear the stars" })),
    );
    expect(f).toHaveBeenLastCalledWith(
      "/g/v1/assets/a1/rating",
      expect.objectContaining({ body: '{"stars":0}' }),
    );
    expect(screen.getByText("1 selected")).toBeTruthy();
  });

  it("works with keys on a focused photo", async () => {
    const f = fetchMock();
    show();
    const tile = screen.getByRole("group", { name: "IMG_1.jpg" });
    await act(async () => fireEvent.keyDown(tile, { key: "h" }));
    expect(f).toHaveBeenCalledWith(
      "/g/v1/assets/a1/like",
      expect.objectContaining({ body: '{"liked":true}' }),
    );
    await act(async () => fireEvent.keyDown(tile, { key: "r" }));
    expect(f).toHaveBeenLastCalledWith(
      "/g/v1/assets/a1/labels",
      expect.objectContaining({ body: '{"labels":["red"]}' }),
    );
    await act(async () => fireEvent.keyDown(tile, { key: "p" }));
    expect(f).toHaveBeenLastCalledWith(
      "/g/v1/assets/a1/labels",
      expect.objectContaining({ body: '{"labels":["red","purple"]}' }),
    );
    // the same key again takes that color away
    await act(async () => fireEvent.keyDown(tile, { key: "r" }));
    expect(f).toHaveBeenLastCalledWith(
      "/g/v1/assets/a1/labels",
      expect.objectContaining({ body: '{"labels":["purple"]}' }),
    );
    await act(async () => fireEvent.keyDown(tile, { key: "ArrowRight" }));
    expect(document.activeElement?.getAttribute("data-asset")).toBe("a2");
  });

  it("shows and sets several labels on one photo", async () => {
    const f = fetchMock();
    const several = {
      ...page,
      items: [asset(1, { labels: ["red", "blue"], likes: 0 }), asset(2, {})],
    };
    const { container } = show({}, several);
    const tile = screen.getByRole("group", { name: "IMG_1.jpg, red, blue" });
    // the frame has the first color and each color has a dot
    expect(tile.getAttribute("data-labeled")).toBe("");
    expect(container.querySelectorAll("[class*=markDot]:not([class*=markDots])")).toHaveLength(2);
    expect(screen.getAllByRole("button", { name: "Label red", pressed: true })).toHaveLength(1);
    expect(screen.getAllByRole("button", { name: "Label blue", pressed: true })).toHaveLength(1);
    await act(async () =>
      fireEvent.click(within(tile).getByRole("button", { name: "Label green" })),
    );
    expect(f).toHaveBeenLastCalledWith(
      "/g/v1/assets/a1/labels",
      expect.objectContaining({ body: '{"labels":["red","green","blue"]}' }),
    );
    await act(async () => fireEvent.click(within(tile).getByRole("button", { name: "Label red" })));
    expect(f).toHaveBeenLastCalledWith(
      "/g/v1/assets/a1/labels",
      expect.objectContaining({ body: '{"labels":["green","blue"]}' }),
    );
  });

  it("takes a mark back when the server does not save it", async () => {
    fetchMock(false);
    show();
    const tile = screen.getByRole("group", { name: "IMG_2.jpg, green, Heart" });
    await act(async () =>
      fireEvent.click(within(tile).getByRole("button", { name: "Remove the heart" })),
    );
    expect(screen.getByRole("status").textContent).toBe(en["client.markFailed"]);
    expect(screen.getByRole("group", { name: "IMG_2.jpg, green, Heart" })).toBeTruthy();
    expect(screen.getByText("1 selected")).toBeTruthy();
  });

  it("offers the five labels in Darktable's order", () => {
    show();
    const tile = screen.getByRole("group", { name: "IMG_1.jpg" });
    const names = within(tile)
      .getAllByRole("button", { name: /^Label / })
      .map((b) => b.getAttribute("aria-label"));
    expect(names).toEqual([
      "Label red",
      "Label yellow",
      "Label green",
      "Label blue",
      "Label purple",
    ]);
  });

  it("opens a photo with a click on it or Enter, not with a click on its marks", async () => {
    fetchMock();
    show();
    const tile = screen.getByRole("group", { name: "IMG_1.jpg" });
    await act(async () => fireEvent.click(within(tile).getByRole("button", { name: "Heart" })));
    expect(push).not.toHaveBeenCalled();
    fireEvent.click(tile);
    expect(push).toHaveBeenLastCalledWith("/s/tok/a/a1");
    fireEvent.keyDown(screen.getByRole("group", { name: "IMG_2.jpg, green, Heart" }), {
      key: "Enter",
    });
    expect(push).toHaveBeenLastCalledWith("/s/tok/a/a2");
  });

  it("hides the tools the photographer turned off", () => {
    show({ stars: false, colorLabels: false });
    expect(screen.queryByRole("button", { name: "4 of 5 stars" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Label green" })).toBeNull();
    expect(screen.getAllByRole("button", { name: "Heart" }).length).toBe(1);
  });

  it("sends the selection and says so", async () => {
    const f = fetchMock();
    show();
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Send selection" })));
    expect(f).toHaveBeenCalledWith("/g/v1/shoots/s/selection:send", { method: "POST" });
    expect(screen.getByRole("status").textContent).toBe("Sent. Rebel Photo can see your picks.");
  });
});

describe("GuestJoin", () => {
  const join = (passwordRequired: boolean) =>
    render(
      <I18nProvider locale="en" messages={en}>
        <GuestJoin
          token="tok"
          studioName="Rebel Photo"
          shootName="Summer"
          passwordRequired={passwordRequired}
        />
      </I18nProvider>,
    );

  it("opens a session with the name and reloads the page", async () => {
    const f = fetchMock();
    join(false);
    expect(screen.getByText("Enter your name so Rebel Photo knows who is picking.")).toBeTruthy();
    expect(screen.queryByLabelText("Password")).toBeNull();
    fireEvent.change(screen.getByLabelText("Your name"), { target: { value: " Leia O. " } });
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Open gallery" })));
    expect(f).toHaveBeenCalledWith(
      "/s/tok/session",
      expect.objectContaining({ body: '{"displayName":"Leia O."}' }),
    );
    expect(refresh).toHaveBeenCalled();
  });

  it("asks for the password and says when it is wrong", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => new Response("{}", { status: 401 })),
    );
    join(true);
    fireEvent.change(screen.getByLabelText("Your name"), { target: { value: "Leia" } });
    fireEvent.change(screen.getByLabelText("Password"), { target: { value: "nope" } });
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Open gallery" })));
    expect(screen.getByRole("alert").textContent).toBe("The password is not right.");
    expect(refresh).not.toHaveBeenCalled();
  });
});
