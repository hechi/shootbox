// SPDX-License-Identifier: AGPL-3.0-only
import type { Annotation, Asset, Comment } from "@/api/types";
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { act, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { Lightbox } from "./Lightbox";

const push = vi.fn();
const replace = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ push, replace, refresh: vi.fn() }) }));

const asset: Asset = {
  id: "a6",
  shootId: "s",
  kind: "photo",
  filename: "IMG_0406.jpg",
  state: "ready",
  width: 3000,
  height: 2000,
  colorProfile: "sRGB IEC61966-2.1",
  createdAt: "2026-12-12T10:00:00Z",
  review: {
    stars: 3,
    likes: 5,
    labels: ["red"],
    mine: { assetId: "a6", version: 1, stars: 4, labels: ["green"], liked: true },
  },
};
const comment: Comment = {
  id: "c1",
  assetId: "a6",
  author: "Leia O.",
  authorIsClient: true,
  body: "Crop tighter?",
  createdAt: new Date().toISOString(),
};

function show(props: Partial<Parameters<typeof Lightbox>[0]> = {}) {
  return render(
    <I18nProvider locale="en" messages={en}>
      <Lightbox
        mode="staff"
        api="/v1"
        asset={asset}
        comments={[comment]}
        annotations={[]}
        index={5}
        total={248}
        strip={[{ asset, href: "/x" }]}
        previousHref="/prev"
        nextHref="/next"
        closeHref="/close"
        tools={{}}
        canDownload
        {...props}
      />
    </I18nProvider>,
  );
}

const fetchMock = (body: unknown = {}, ok = true) => {
  const f = vi.fn(async () => new Response(JSON.stringify(body), { status: ok ? 200 : 500 }));
  vi.stubGlobal("fetch", f);
  return f;
};

afterEach(() => {
  sessionStorage.clear();
  vi.unstubAllGlobals();
  push.mockReset();
});

describe("Lightbox", () => {
  it("shows the file, its position, the photographer's own marks and the likes of everybody", () => {
    show();
    expect(screen.getByRole("heading", { level: 1 }).textContent).toBe("IMG_0406.jpg6 / 248");
    expect(screen.getByRole("img", { name: "Photo IMG_0406.jpg" }).getAttribute("src")).toBe(
      "/v1/assets/a6/renditions/preview",
    );
    expect(screen.getByRole("link", { name: "Download" }).getAttribute("href")).toBe(
      "/v1/assets/a6/download",
    );
    // the chosen star clears the rating when clicked again
    expect(
      screen.getByRole("button", { name: "Clear the stars" }).getAttribute("aria-pressed"),
    ).toBe("true");
    expect(screen.getByRole("button", { name: "3 of 5 stars" }).getAttribute("aria-pressed")).toBe(
      "true",
    );
    expect(screen.getByRole("button", { name: "5 of 5 stars" }).getAttribute("aria-pressed")).toBe(
      "false",
    );
    expect(screen.getByRole("button", { name: "Label green" }).getAttribute("aria-pressed")).toBe(
      "true",
    );
    expect(screen.getByRole("button", { name: "♥ Liked 5" })).toBeTruthy();
    expect(screen.getByText("Crop tighter?")).toBeTruthy();
    expect(screen.getByText("just now")).toBeTruthy();
  });

  it("saves marks and counts the like at once", async () => {
    const f = fetchMock();
    show();
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "♥ Liked 5" })));
    expect(f).toHaveBeenCalledWith(
      "/v1/assets/a6/like",
      expect.objectContaining({ body: '{"liked":false}' }),
    );
    expect(screen.getByRole("button", { name: "♡ Like 4" })).toBeTruthy();
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Maybe" })));
    expect(f).toHaveBeenLastCalledWith(
      "/v1/assets/a6/flag",
      expect.objectContaining({ body: '{"flag":"maybe"}' }),
    );
  });

  it("colors a chosen flag: Yes green, Maybe yellow, No red, unless the gallery has that off", async () => {
    fetchMock();
    const { unmount } = show();
    const pill = (name: string) => screen.getByRole("button", { name });
    await act(async () => fireEvent.click(pill("Maybe")));
    expect(pill("Maybe").getAttribute("aria-pressed")).toBe("true");
    expect(pill("Maybe").className).toMatch(/flagOn/);
    expect(pill("Maybe").className).toMatch(/flagMaybe/);
    await act(async () => fireEvent.click(pill("No")));
    expect(pill("No").className).toMatch(/flagNo/);
    expect(pill("Maybe").className).not.toMatch(/flagOn|flagMaybe/); // only the chosen one
    await act(async () => fireEvent.click(pill("Yes")));
    expect(pill("Yes").className).toMatch(/flagOn/);
    expect(pill("Yes").className).not.toMatch(/flagMaybe|flagNo/);
    unmount();

    // off: a chosen flag is green whichever it is
    show({ tools: { coloredFlags: false } });
    await act(async () => fireEvent.click(pill("Maybe")));
    expect(pill("Maybe").className).toMatch(/flagOn/);
    expect(pill("Maybe").className).not.toMatch(/flagMaybe/);
    await act(async () => fireEvent.click(pill("No")));
    expect(pill("No").className).toMatch(/flagOn/);
    expect(pill("No").className).not.toMatch(/flagNo/);
  });

  it("switches colors on and off, several at once, and says which are on", async () => {
    const f = fetchMock();
    show();
    // the team's own labels of the file are green
    expect(screen.getByText("Green. Click a color to add or remove it.")).toBeTruthy();
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Label blue" })));
    expect(f).toHaveBeenLastCalledWith(
      "/v1/assets/a6/labels",
      expect.objectContaining({ body: '{"labels":["green","blue"]}' }),
    );
    expect(screen.getByRole("button", { name: "Label green" }).getAttribute("aria-pressed")).toBe(
      "true",
    );
    expect(screen.getByRole("button", { name: "Label blue" }).getAttribute("aria-pressed")).toBe(
      "true",
    );
    expect(screen.getByText("Green + Blue. Click a color to add or remove it.")).toBeTruthy();
    // a check mark on each color that is on, so it is not the color alone
    expect(screen.getByRole("button", { name: "Label blue" }).textContent).toBe("✓");
    expect(screen.getByRole("button", { name: "Label red" }).textContent).toBe("");
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Label green" })));
    expect(f).toHaveBeenLastCalledWith(
      "/v1/assets/a6/labels",
      expect.objectContaining({ body: '{"labels":["blue"]}' }),
    );
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Label blue" })));
    expect(f).toHaveBeenLastCalledWith(
      "/v1/assets/a6/labels",
      expect.objectContaining({ body: '{"labels":[]}' }),
    );
    expect(screen.getByText("Click a color to add it.")).toBeTruthy();
  });

  it("toggles a color with its key, next to the ones that are on", async () => {
    const f = fetchMock();
    show();
    await act(async () => fireEvent.keyDown(window, { key: "r" }));
    expect(f).toHaveBeenLastCalledWith(
      "/v1/assets/a6/labels",
      expect.objectContaining({ body: '{"labels":["red","green"]}' }),
    );
    await act(async () => fireEvent.keyDown(window, { key: "g" }));
    expect(f).toHaveBeenLastCalledWith(
      "/v1/assets/a6/labels",
      expect.objectContaining({ body: '{"labels":["red"]}' }),
    );
  });

  it("takes the colors back when the server does not save them", async () => {
    fetchMock({}, false);
    show();
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Label blue" })));
    expect(screen.getByRole("button", { name: "Label blue" }).getAttribute("aria-pressed")).toBe(
      "false",
    );
    expect(screen.getByText("Green. Click a color to add or remove it.")).toBeTruthy();
  });

  it("goes through the files and closes with the keys, and marks with them", async () => {
    const f = fetchMock();
    show();
    fireEvent.keyDown(window, { key: "ArrowRight" });
    expect(push).toHaveBeenLastCalledWith("/next");
    fireEvent.keyDown(window, { key: "ArrowLeft" });
    expect(push).toHaveBeenLastCalledWith("/prev");
    fireEvent.keyDown(window, { key: "Escape" });
    expect(push).toHaveBeenLastCalledWith("/close");
    await act(async () => fireEvent.keyDown(window, { key: "2" }));
    expect(f).toHaveBeenLastCalledWith(
      "/v1/assets/a6/rating",
      expect.objectContaining({ body: '{"stars":2}' }),
    );
    // not while typing a comment
    fireEvent.keyDown(screen.getByRole("textbox", { name: "Add a comment" }), {
      key: "ArrowRight",
    });
    expect(push).toHaveBeenCalledTimes(3);
  });

  it("sends a comment and shows it", async () => {
    const f = fetchMock({
      ...comment,
      id: "c2",
      author: "Han Solo",
      authorIsClient: false,
      body: "Will do.",
    });
    show();
    fireEvent.change(screen.getByRole("textbox", { name: "Add a comment" }), {
      target: { value: " Will do. " },
    });
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Send" })));
    expect(f).toHaveBeenCalledWith(
      "/v1/assets/a6/comments",
      expect.objectContaining({ body: '{"body":"Will do."}' }),
    );
    expect(screen.getByText("Will do.")).toBeTruthy();
    expect(screen.getByText("Han S.")).toBeTruthy();
  });

  it("draws with the pen, saves the stroke and takes it back with Undo", async () => {
    const f = fetchMock({
      id: "n1",
      assetId: "a6",
      author: "Han Solo",
      createdAt: "",
      shape: {
        type: "freehand",
        points: [
          [0.1, 0.1],
          [0.5, 0.5],
        ],
      },
    });
    const { container } = show();
    fireEvent.click(screen.getByRole("button", { name: "Pen" }));
    const svg = container.querySelector("svg")!;
    svg.getBoundingClientRect = () => ({ left: 0, top: 0, width: 100, height: 100 }) as DOMRect;
    svg.setPointerCapture = () => {};
    fireEvent.pointerDown(svg, { clientX: 10, clientY: 10, pointerId: 1 });
    fireEvent.pointerMove(svg, { clientX: 30, clientY: 30, pointerId: 1 });
    await act(async () => fireEvent.pointerUp(svg, { clientX: 30, clientY: 30, pointerId: 1 }));
    expect(f).toHaveBeenCalledWith(
      "/v1/assets/a6/annotations",
      expect.objectContaining({ method: "POST" }),
    );
    const sent = JSON.parse((f.mock.calls[0] as unknown as [string, { body: string }])[1].body);
    expect(sent.shape).toMatchObject({
      type: "freehand",
      color: "#e5483b",
      points: [
        [0.1, 0.1],
        [0.3, 0.3],
      ],
    });
    expect(container.querySelectorAll("svg path")).toHaveLength(1);
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Undo" })));
    expect(f).toHaveBeenLastCalledWith("/v1/annotations/n1", { method: "DELETE" });
    expect(container.querySelectorAll("svg path")).toHaveLength(0);
  });

  it("for a guest: own marks, the guest proxy, and only the tools of the link", () => {
    show({
      mode: "guest",
      api: "/g/v1",
      asset: { ...asset, review: { stars: 2, likes: 1 } },
      tools: { flags: false, annotations: false, comments: false },
      canDownload: false,
    });
    expect(
      screen.getAllByRole("button", { pressed: true, name: /of 5 stars|Clear the stars/ }),
    ).toHaveLength(2);
    expect(screen.getByRole("button", { name: "♥ Liked" })).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Maybe" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Pen" })).toBeNull();
    expect(screen.queryByRole("textbox", { name: "Add a comment" })).toBeNull();
    expect(screen.queryByRole("link", { name: "Download" })).toBeNull();
    expect(screen.getByRole("img", { name: "Photo IMG_0406.jpg" }).getAttribute("src")).toBe(
      "/g/v1/assets/a6/renditions/preview",
    );
  });

  it("the proofing theme has the canvas brightness and the ICC profile, and no pen", () => {
    localStorage.clear();
    const { container } = show({ theme: "light-gray" });
    expect(screen.getByText(/ICC: sRGB IEC61966-2\.1\s+Soft proof off/)).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Pen" })).toBeNull();
    const slider = screen.getByRole("slider", { name: "Canvas brightness" });
    fireEvent.change(slider, { target: { value: "80" } });
    expect(localStorage.getItem("sb.proof.brightness")).toBe("80");
    expect((container.firstChild as HTMLElement).style.getPropertyValue("--canvas")).toBe(
      "hsl(0 0% 70%)",
    );
  });
});

describe("Lightbox with a clip", () => {
  const clip: Asset = {
    ...asset,
    id: "v3",
    kind: "video",
    filename: "CLIP_0004.mp4",
    durationMs: 24000,
    width: 1920,
    height: 1080,
  };
  const at = (id: string, startMs: number, endMs?: number): Comment => ({
    ...comment,
    id,
    assetId: "v3",
    body: `note ${id}`,
    timecode: { startMs, endMs },
  });

  it("shows the player, the clips and the comments in the order of the clip", () => {
    show({
      asset: clip,
      index: 2,
      total: 6,
      strip: [{ asset: clip, href: "/x" }],
      comments: [
        { ...comment, id: "reply", body: "reply" },
        at("late", 15000),
        at("early", 7000, 9000),
      ],
    });
    expect(screen.getByRole("heading", { level: 1 }).textContent).toMatch(
      /CLIP_0004\.mp4\s*3 \/ 6 clips/,
    );
    expect(screen.getByText("0:00 / 0:24")).toBeTruthy();
    expect(screen.getByRole("heading", { name: "Clips in this shoot" })).toBeTruthy();
    expect(screen.getByText("Comments on the timeline")).toBeTruthy();
    const bodies = screen.getAllByRole("listitem").map((li) => li.textContent);
    expect(bodies.findIndex((b) => b?.includes("note early"))).toBeLessThan(
      bodies.findIndex((b) => b?.includes("note late")),
    );
    expect(bodies.at(-1)).toContain("reply");
  });

  it("goes to a comment's time and takes its range for the next comment", () => {
    show({ asset: clip, comments: [at("early", 7000, 9000)] });
    fireEvent.click(screen.getByRole("button", { name: "Go to 0:07" }));
    expect(screen.getByText("0:07 / 0:24")).toBeTruthy();
    expect(screen.getByLabelText("Add a comment").getAttribute("placeholder")).toBe(
      "Comment at 0:07 – 0:09",
    );
  });

  it("sends a comment with the time it belongs to", async () => {
    const fetchMock = vi.fn(
      async (_url: string, init?: RequestInit) =>
        new Response(
          JSON.stringify({
            ...comment,
            id: "new",
            body: "hi",
            timecode: JSON.parse(String(init?.body)).timecode,
          }),
          {
            status: 201,
          },
        ),
    );
    vi.stubGlobal("fetch", fetchMock);
    show({ asset: clip, comments: [at("early", 7000)] });
    fireEvent.click(screen.getByRole("button", { name: "Go to 0:07" }));
    fireEvent.change(screen.getByLabelText("Add a comment"), { target: { value: "hi" } });
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Send" })));
    expect(fetchMock.mock.calls[0]![0]).toBe("/v1/assets/v3/comments");
    expect(JSON.parse(String(fetchMock.mock.calls[0]![1]?.body))).toEqual({
      body: "hi",
      timecode: { startMs: 7000 },
    });
    vi.unstubAllGlobals();
  });

  it("keeps the track's own arrow keys, and C goes to the comment field", () => {
    show({ asset: clip, comments: [] });
    push.mockClear();
    const track = screen.getByRole("slider", { name: "Position in the clip" });
    fireEvent.keyDown(track, { key: "ArrowRight" });
    expect(push).not.toHaveBeenCalled();
    expect(screen.getByText("0:05 / 0:24")).toBeTruthy();
    fireEvent.keyDown(track, { key: "c" });
    expect(document.activeElement).toBe(screen.getByLabelText("Add a comment"));
  });

  it("has no player for a photo", () => {
    show();
    expect(screen.queryByRole("slider")).toBeNull();
    expect(screen.queryByText("Clips in this shoot")).toBeNull();
  });
});

describe("Lightbox on a phone", () => {
  it("opens the comments from the Comment button and closes them again", () => {
    show();
    const open = screen.getByRole("button", { name: "Comment" });
    expect(open.getAttribute("aria-expanded")).toBe("false");
    fireEvent.click(open);
    expect(open.getAttribute("aria-expanded")).toBe("true");
    fireEvent.click(screen.getByRole("button", { name: "Close comments" }));
    expect(open.getAttribute("aria-expanded")).toBe("false");
  });

  it("turns the pen on with Draw, and has no Comment button when comments are off", () => {
    const { unmount } = show();
    const draw = screen.getByRole("button", { name: "Draw" });
    expect(draw.getAttribute("aria-pressed")).toBe("false");
    fireEvent.click(draw);
    expect(draw.getAttribute("aria-pressed")).toBe("true");
    expect(screen.getByRole("button", { name: "Pen" }).getAttribute("aria-pressed")).toBe("true");
    unmount();
    show({ tools: { comments: false, annotations: false } });
    expect(screen.queryByRole("button", { name: "Comment" })).toBeNull();
    expect(screen.queryByRole("button", { name: "Draw" })).toBeNull();
  });

  it("goes to the next photo with a swipe to the left, and to the previous with one to the right", () => {
    const { container } = show();
    const stage = container.querySelector("[class*='stage']")!;
    const swipe = (from: number, to: number) => {
      fireEvent.touchStart(stage, { touches: [{ clientX: from }] });
      fireEvent.touchEnd(stage, { changedTouches: [{ clientX: to }] });
    };
    push.mockClear();
    swipe(300, 100);
    expect(push).toHaveBeenLastCalledWith("/next");
    swipe(100, 300);
    expect(push).toHaveBeenLastCalledWith("/prev");
    // a short move is a tap
    push.mockClear();
    swipe(200, 170);
    expect(push).not.toHaveBeenCalled();
  });

  it("does not swipe away while the pen is on", () => {
    const { container } = show({ initialPen: true });
    const stage = container.querySelector("[class*='stage']")!;
    push.mockClear();
    fireEvent.touchStart(stage, { touches: [{ clientX: 300 }] });
    fireEvent.touchEnd(stage, { changedTouches: [{ clientX: 50 }] });
    expect(push).not.toHaveBeenCalled();
  });

  it("with versions, shows the bar and the picture of the version chosen", () => {
    const revisions = [
      {
        number: 2,
        state: "ready",
        status: "awaiting-approval",
        approved: false,
        createdBy: "H",
        createdAt: "x",
      },
      {
        number: 1,
        state: "ready",
        status: "awaiting-approval",
        approved: false,
        createdBy: "H",
        createdAt: "x",
      },
    ] as const;
    const { container } = show({ mode: "guest", api: "/g/v1", revisions: [...revisions] });
    expect(screen.getByText("Version 2 of 2")).toBeTruthy();
    fireEvent.click(screen.getByRole("button", { name: "Show version 1" }));
    const img = container.querySelector("img[alt^='Photo']") as HTMLImageElement;
    expect(img.getAttribute("src")).toBe("/g/v1/assets/a6/renditions/preview?revision=1");
    fireEvent.click(screen.getByRole("button", { name: "Show version 2" }));
    expect(
      (container.querySelector("img[alt^='Photo']") as HTMLImageElement).getAttribute("src"),
    ).toBe("/g/v1/assets/a6/renditions/preview");
  });

  it("without versions there is no bar", () => {
    show({ mode: "guest", api: "/g/v1" });
    expect(screen.queryByText(/Version \d of/)).toBeNull();
  });

  const stroke = (id: string, revision: number, mine: boolean): Annotation => ({
    id,
    assetId: "a6",
    author: mine ? "Han Solo" : "Leia O.",
    createdAt: "2026-12-12T10:00:00Z",
    revision,
    mine,
    shape: {
      type: "freehand",
      points: [
        [0.1, 0.1],
        [0.5, 0.5],
      ],
    },
  });

  it("leaves the scribbles off the picture on a click or with S, and shows the same ones again", async () => {
    const f = fetchMock({});
    const { container } = show({
      asset: { ...asset, currentRevision: 1 },
      annotations: [stroke("old", 1, true), stroke("theirs", 1, false)],
    });
    const paths = () => container.querySelectorAll("svg path").length;
    expect(paths()).toBe(2);
    const toggle = () => screen.getByRole("button", { name: /^(Hide|Show) scribbles$/ });
    expect(toggle().textContent).toBe("Hide scribbles");
    await act(async () => fireEvent.click(toggle()));
    expect(paths()).toBe(0);
    expect(toggle().textContent).toBe("Show scribbles");
    expect(toggle().getAttribute("aria-pressed")).toBe("true");
    // a hidden drawing is not taken back by mistake
    expect((screen.getByRole("button", { name: "Undo" }) as HTMLButtonElement).disabled).toBe(true);
    expect(f).not.toHaveBeenCalled(); // nothing is deleted or saved: they are only not shown
    await act(async () => fireEvent.keyDown(window, { key: "s" }));
    expect(paths()).toBe(2);
    expect(toggle().textContent).toBe("Hide scribbles");
    await act(async () => fireEvent.keyDown(window, { key: "S" }));
    expect(paths()).toBe(0);
    // the pen, or a pen color, shows them again: nobody draws on a bare picture
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Pen" })));
    expect(paths()).toBe(2);
    await act(async () => fireEvent.keyDown(window, { key: "s" }));
    expect(paths()).toBe(0);
    await act(async () =>
      fireEvent.click(screen.getAllByRole("button", { name: /^Pen color/ })[1]!),
    );
    expect(paths()).toBe(2);
  });

  it("keeps the scribbles off for the visit, in the next file too, until the lightbox is closed", async () => {
    const stroked = {
      asset: { ...asset, currentRevision: 1 },
      annotations: [stroke("old", 1, true)],
    };
    const first = show(stroked);
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Hide scribbles" })));
    first.unmount();
    // the next file: a new lightbox
    const next = show(stroked);
    expect(next.container.querySelectorAll("svg path")).toHaveLength(0);
    expect(screen.getByRole("button", { name: "Show scribbles" })).toBeTruthy();
    // closing it ends the visit
    fireEvent.click(screen.getByRole("link", { name: "‹ Close" }));
    next.unmount();
    const reopened = show(stroked);
    expect(reopened.container.querySelectorAll("svg path")).toHaveLength(1);
    // so does Escape
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Hide scribbles" })));
    fireEvent.keyDown(window, { key: "Escape" });
    expect(push).toHaveBeenLastCalledWith("/close");
    reopened.unmount();
    expect(show(stroked).container.querySelectorAll("svg path")).toHaveLength(1);
  });

  it("has no scribble switch, and no S key, where drawing is off", async () => {
    const { container } = show({
      annotations: [stroke("theirs", 1, false)],
      tools: { annotations: false },
    });
    expect(screen.queryByRole("button", { name: /scribbles$/ })).toBeNull();
    fireEvent.keyDown(window, { key: "s" });
    expect(container.querySelectorAll("svg path")).toHaveLength(1);
  });

  it("takes back a drawing made in an earlier visit, but not another person's", async () => {
    const f = fetchMock({});
    const { container } = show({
      asset: { ...asset, currentRevision: 1 },
      annotations: [stroke("old", 1, true), stroke("theirs", 1, false)],
    });
    expect(container.querySelectorAll("svg path")).toHaveLength(2);
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Undo" })));
    expect(f).toHaveBeenLastCalledWith("/v1/annotations/old", { method: "DELETE" });
    expect(container.querySelectorAll("svg path")).toHaveLength(1);
    // only the other person's drawing is left: nothing of mine to take back
    expect((screen.getByRole("button", { name: "Undo" }) as HTMLButtonElement).disabled).toBe(true);
  });

  it("shows the drawings of the version on show, and draws on that version", async () => {
    const revision = (number: number) =>
      ({
        number,
        state: "ready",
        status: "awaiting-approval",
        approved: false,
        createdBy: "H",
        createdAt: "x",
      }) as const;
    const f = fetchMock({ ...stroke("n1", 1, true) });
    const { container } = show({
      mode: "guest",
      api: "/g/v1",
      asset: { ...asset, currentRevision: 2 },
      revisions: [revision(2), revision(1)],
      annotations: [stroke("on1", 1, true), stroke("on2", 2, false)],
    });
    // version 2 is on show: only its drawing
    expect(container.querySelectorAll("svg path")).toHaveLength(1);
    fireEvent.click(screen.getByRole("button", { name: "Show version 1" }));
    expect(container.querySelectorAll("svg path")).toHaveLength(1);
    // the one of version 1 is mine and can be taken back there
    expect((screen.getByRole("button", { name: "Undo" }) as HTMLButtonElement).disabled).toBe(
      false,
    );
    fireEvent.click(screen.getByRole("button", { name: "Pen" }));
    const svg = container.querySelector("svg")!;
    svg.getBoundingClientRect = () => ({ left: 0, top: 0, width: 100, height: 100 }) as DOMRect;
    svg.setPointerCapture = () => {};
    fireEvent.pointerDown(svg, { clientX: 10, clientY: 10, pointerId: 1 });
    fireEvent.pointerMove(svg, { clientX: 30, clientY: 30, pointerId: 1 });
    await act(async () => fireEvent.pointerUp(svg, { clientX: 30, clientY: 30, pointerId: 1 }));
    const sent = JSON.parse((f.mock.calls[0] as unknown as [string, { body: string }])[1].body);
    expect(sent.revision).toBe(1);
  });
});

describe("Lightbox, client feedback", () => {
  const state = (assetId: string, extra: object) => ({ assetId, version: 1, ...extra });
  const picks = {
    feedback: {
      average: 4.3,
      rated: 3,
      likes: 3,
      labels: { red: 0, yellow: 0, green: 2, blue: 0, purple: 1 },
      flags: { yes: 2, maybe: 1, no: 0 },
      clients: 4,
    },
    quiet: ["Luke S."],
    items: [
      { actor: "Han S.", actorKind: "team" as const, state: state("a6", { stars: 2 }) },
      {
        actor: "Leia O.",
        actorKind: "client" as const,
        state: state("a6", { stars: 5, labels: ["green"], flag: "yes" }),
      },
      {
        actor: "Lando C.",
        actorKind: "client" as const,
        state: state("a6", { stars: 4, labels: ["green"], flag: "maybe" }),
      },
    ],
  };

  it("shows the average, the colors with names, each client and who is quiet", () => {
    show({ clientFeedback: picks as never });
    const block = screen.getByRole("region", { name: "Client feedback" });
    expect(block.textContent).toContain("4.3");
    expect(block.textContent).toContain("3 rated");
    expect(block.textContent).toContain("3 of 4 clients");
    expect(block.textContent).toContain("3 liked");
    const green = screen.getByLabelText(/Green 2/);
    expect(green.getAttribute("data-names")).toBe("Green: Leia O., Lando C.");
    expect(screen.getByLabelText("Red 0")).toBeTruthy();
    expect(block.textContent).toContain("Leia O.");
    expect(block.textContent).toContain("Maybe");
    expect(block.textContent).toContain("Luke S.");
    expect(block.textContent).toContain("nothing marked yet");
    // the team's own marks are not the clients'
    expect(block.textContent).not.toContain("Han S.");
  });

  it("is not there without feedback, and never for a guest", () => {
    show();
    expect(screen.queryByRole("region", { name: "Client feedback" })).toBeNull();
    show({ mode: "guest", api: "/g/v1", clientFeedback: picks as never });
    expect(screen.queryByRole("region", { name: "Client feedback" })).toBeNull();
  });
});

describe("Lightbox full screen", () => {
  const original = {
    enabled: Object.getOwnPropertyDescriptor(document, "fullscreenEnabled"),
    element: Object.getOwnPropertyDescriptor(document, "fullscreenElement"),
  };
  let current: Element | null = null;
  const request = vi.fn();
  const exit = vi.fn();

  const enter = (el: Element) => {
    current = el;
    document.dispatchEvent(new Event("fullscreenchange"));
  };
  const leave = () => {
    current = null;
    document.dispatchEvent(new Event("fullscreenchange"));
  };

  const support = (on: boolean) => {
    Object.defineProperty(document, "fullscreenEnabled", { configurable: true, value: on });
    Object.defineProperty(document, "fullscreenElement", {
      configurable: true,
      get: () => current,
    });
    request.mockImplementation(async function (this: Element) {
      enter(this);
    });
    exit.mockImplementation(async () => leave());
    HTMLElement.prototype.requestFullscreen = request;
    document.exitFullscreen = exit;
  };

  afterEach(() => {
    current = null;
    request.mockReset();
    exit.mockReset();
    for (const [key, d] of Object.entries(original)) {
      const name = key === "enabled" ? "fullscreenEnabled" : "fullscreenElement";
      if (d) Object.defineProperty(document, name, d);
      else delete (document as unknown as Record<string, unknown>)[name];
    }
  });

  it("has no button where the browser cannot show the picture full screen", () => {
    support(false);
    show();
    expect(screen.queryByRole("button", { name: /Fullscreen/ })).toBeNull();
    fireEvent.keyDown(window, { key: "f" });
    expect(request).not.toHaveBeenCalled();
  });

  it("has one button in the proofing theme, in the brightness row", () => {
    support(true);
    show({ theme: "light-gray" });
    expect(screen.getAllByRole("button", { name: /Fullscreen/ })).toHaveLength(1);
  });

  it("shows the picture alone, with F and the button, and leaves it with Escape or F", async () => {
    support(true);
    const f = fetchMock();
    const { container } = show();
    const root = container.firstElementChild as HTMLElement;
    expect(root.className).not.toMatch(/full\b/);
    await act(async () => fireEvent.click(screen.getByRole("button", { name: /Fullscreen/ })));
    expect(request).toHaveBeenCalledTimes(1);
    expect(root.className).toMatch(/_full_/);
    expect(screen.getByText(/Esc leaves fullscreen ← → next photo S scribbles/)).toBeTruthy();

    // only moving on, S and F work; nothing is marked on a picture without its marks
    await act(async () => fireEvent.keyDown(window, { key: "3" }));
    await act(async () => fireEvent.keyDown(window, { key: "r" }));
    await act(async () => fireEvent.keyDown(window, { key: "h" }));
    expect(f).not.toHaveBeenCalled();
    fireEvent.keyDown(window, { key: "ArrowRight" });
    expect(push).toHaveBeenLastCalledWith("/next");
    push.mockClear();

    // Escape leaves full screen and does not close the lightbox; a second Escape does
    await act(async () => fireEvent.keyDown(window, { key: "Escape" }));
    expect(exit).toHaveBeenCalledTimes(1);
    expect(root.className).not.toMatch(/_full_/);
    expect(push).not.toHaveBeenCalled();
    fireEvent.keyDown(window, { key: "Escape" });
    expect(push).toHaveBeenLastCalledWith("/close");
    push.mockClear();

    // F goes in and out
    await act(async () => fireEvent.keyDown(window, { key: "f" }));
    expect(request).toHaveBeenCalledTimes(2);
    expect(root.className).toMatch(/_full_/);
    await act(async () => fireEvent.keyDown(window, { key: "F" }));
    expect(exit).toHaveBeenCalledTimes(2);
    expect(root.className).not.toMatch(/_full_/);
    // the lightbox left full screen itself, so the next Escape closes it at once
    fireEvent.keyDown(window, { key: "Escape" });
    expect(push).toHaveBeenLastCalledWith("/close");
    push.mockClear();

    // the browser's own Escape ends full screen; the same key press does not also close the lightbox
    await act(async () => fireEvent.keyDown(window, { key: "f" }));
    await act(async () => leave());
    fireEvent.keyDown(window, { key: "Escape" });
    expect(push).not.toHaveBeenCalled();
  });

  it("closes the lightbox with Escape when it is not full screen, and leaves out S where drawing is off", () => {
    support(true);
    show({ tools: { annotations: false } });
    fireEvent.keyDown(window, { key: "Escape" });
    expect(push).toHaveBeenLastCalledWith("/close");
    // the button is there without the pen row
    expect(screen.getByRole("button", { name: /Fullscreen/ })).toBeTruthy();
  });

  it("fades the hint away after a few seconds", async () => {
    support(true);
    vi.useFakeTimers();
    try {
      show({ tools: { annotations: false } });
      await act(async () => {
        enter(document.documentElement);
      });
      expect(screen.getByText(/^Esc leaves fullscreen ← → next photo$/)).toBeTruthy();
      await act(async () => {
        vi.advanceTimersByTime(4100);
      });
      expect(screen.queryByText(/Esc leaves fullscreen/)).toBeNull();
    } finally {
      vi.useRealTimers();
    }
  });
});

describe("Lightbox info (screen 36)", () => {
  const info = {
    ...asset,
    mimeType: "image/jpeg",
    size: 4_200_000,
    capturedAt: "2026-12-12T18:42:00Z",
    currentRevision: 3,
    caption: "Golden hour.",
    tags: ["pier"],
  };
  type Call = { url: string; method: string; body?: unknown };
  const stub = (respond: (c: Call) => Response) => {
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
  };

  it("has no Info tab for people who may not edit the file", () => {
    show();
    expect(screen.queryByRole("tab", { name: "Info" })).toBeNull();
    expect(screen.getByRole("heading", { name: "Feedback" })).toBeTruthy();
  });

  it("shows the details and saves only what changed", async () => {
    const calls = stub(
      (c) =>
        new Response(
          JSON.stringify({ ...info, filename: "pier.jpg", tags: ["pier", "sunset"], ...c.body! }),
          { status: 200 },
        ),
    );
    show({ asset: info, canEdit: true });
    fireEvent.click(screen.getByRole("tab", { name: "Info" }));
    expect(screen.getByRole("tab", { name: "Info" }).getAttribute("aria-selected")).toBe("true");
    expect(screen.queryByRole("group", { name: "Rating" })).toBeNull();
    expect(screen.getByText("JPEG photo")).toBeTruthy();
    expect(screen.getByText("3000 × 2000 · 4.2 MB")).toBeTruthy();
    expect(screen.getByText("12 Dec 2026, 18:42")).toBeTruthy();
    expect(screen.getByText("V3 of 3")).toBeTruthy();
    expect(screen.getByText(".jpg")).toBeTruthy();

    const name = screen.getByLabelText("File name") as HTMLInputElement;
    expect(name.value).toBe("IMG_0406");
    // typing in the field does not mark the file
    fireEvent.keyDown(name, { key: "5" });
    fireEvent.change(name, { target: { value: "pier" } });
    fireEvent.click(screen.getByRole("button", { name: "+ Add tag" }));
    const tag = screen.getByLabelText("New tag");
    fireEvent.change(tag, { target: { value: "sunset" } });
    fireEvent.keyDown(tag, { key: "Enter" });
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Save" }));
    });
    expect(calls).toEqual([
      {
        url: "/v1/assets/a6",
        method: "PATCH",
        body: { filename: "pier.jpg", tags: ["pier", "sunset"] },
      },
    ]);
    expect(screen.getByText("Saved.")).toBeTruthy();
    expect(screen.getByRole("heading", { level: 1 }).textContent).toBe("pier.jpg6 / 248");
  });

  it("says why a name is refused", async () => {
    stub(
      () =>
        new Response(
          JSON.stringify({
            code: "validation",
            errors: [{ field: "filename", code: "asset.filename.taken" }],
          }),
          { status: 422 },
        ),
    );
    show({ asset: info, canEdit: true, initialTab: "info" });
    fireEvent.change(screen.getByLabelText("File name"), { target: { value: "IMG_0407" } });
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Save" }));
    });
    expect(screen.getByText("Another file in this shoot has this name.")).toBeTruthy();
  });

  it("clears the caption, takes a tag away, and asks before removing the file", async () => {
    const calls = stub((c) =>
      c.method === "DELETE"
        ? new Response(null, { status: 204 })
        : new Response(JSON.stringify({ ...info, caption: undefined, tags: [] }), { status: 200 }),
    );
    show({ asset: info, canEdit: true, initialTab: "info" });
    fireEvent.change(screen.getByLabelText("Caption"), { target: { value: "  " } });
    fireEvent.click(screen.getByRole("button", { name: "Remove the tag pier" }));
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Save" }));
    });
    expect(calls[0]!.body).toEqual({ caption: null, tags: [] });

    fireEvent.click(screen.getByRole("button", { name: "Remove file…" }));
    const dialog = screen.getByRole("alertdialog", { name: "Remove 1 file for good?" });
    // the lightbox's keys stay quiet while the question is open
    fireEvent.keyDown(within(dialog).getByRole("button", { name: "Cancel" }), {
      key: "ArrowRight",
    });
    expect(push).not.toHaveBeenCalled();
    await act(async () => {
      fireEvent.click(within(dialog).getByRole("button", { name: "Remove 1 file" }));
    });
    expect(calls.at(-1)).toEqual({ url: "/v1/assets/a6", method: "DELETE", body: undefined });
    expect(replace).toHaveBeenCalledWith("/next");
  });

  it("goes on to the first file after the last, with the keys, a swipe and the link, and says so there", () => {
    vi.useFakeTimers();
    try {
      const { container } = show({ nextHref: "/first", nextWraps: true });
      const stage = container.querySelector("[class*='stage']")!;
      expect(screen.queryByText("That was the last file. Back at the first one.")).toBeNull();
      const flagged = () => sessionStorage.getItem("shootbox.lightbox.wrapped");

      fireEvent.keyDown(window, { key: "ArrowRight" });
      expect(push).toHaveBeenLastCalledWith("/first");
      expect(flagged()).toBe("1");
      sessionStorage.clear();

      fireEvent.touchStart(stage, { touches: [{ clientX: 300 }] });
      fireEvent.touchEnd(stage, { changedTouches: [{ clientX: 100 }] });
      expect(push).toHaveBeenLastCalledWith("/first");
      expect(flagged()).toBe("1");
      sessionStorage.clear();

      // going back is not a wrap
      fireEvent.keyDown(window, { key: "ArrowLeft" });
      expect(push).toHaveBeenLastCalledWith("/prev");
      expect(flagged()).toBeNull();
      fireEvent.click(screen.getByRole("link", { name: "Next file", hidden: true }));
      expect(flagged()).toBe("1");
    } finally {
      vi.useRealTimers();
    }
  });

  it("does not flag a move to a file that really is next", () => {
    show();
    fireEvent.keyDown(window, { key: "ArrowRight" });
    expect(push).toHaveBeenLastCalledWith("/next");
    expect(sessionStorage.getItem("shootbox.lightbox.wrapped")).toBeNull();
  });

  it("shows a short message on arriving from the last file, once, and takes it away again", () => {
    vi.useFakeTimers();
    try {
      sessionStorage.setItem("shootbox.lightbox.wrapped", "1");
      show();
      const toast = screen.getByText("That was the last file. Back at the first one.");
      expect(toast.getAttribute("role")).toBe("status");
      // the flag is used up, so a reload does not say it again
      expect(sessionStorage.getItem("shootbox.lightbox.wrapped")).toBeNull();
      act(() => {
        vi.advanceTimersByTime(3600);
      });
      expect(screen.queryByText("That was the last file. Back at the first one.")).toBeNull();
    } finally {
      vi.useRealTimers();
    }
  });

  it("shows no message on an ordinary visit", () => {
    show();
    expect(screen.queryByText("That was the last file. Back at the first one.")).toBeNull();
  });

  it("keeps going to the file before when the last file is removed", async () => {
    stub((c) =>
      c.method === "DELETE"
        ? new Response(null, { status: 204 })
        : new Response(JSON.stringify(info), { status: 200 }),
    );
    show({ asset: info, canEdit: true, initialTab: "info", nextHref: "/first", nextWraps: true });
    fireEvent.click(screen.getByRole("button", { name: "Remove file…" }));
    const dialog = screen.getByRole("alertdialog", { name: "Remove 1 file for good?" });
    await act(async () => {
      fireEvent.click(within(dialog).getByRole("button", { name: "Remove 1 file" }));
    });
    expect(replace).toHaveBeenCalledWith("/prev");
  });

  it("shows clients the caption, and no tags", () => {
    show({ mode: "guest", api: "/g/v1", asset: info });
    expect(screen.getByText("Golden hour.")).toBeTruthy();
    expect(screen.queryByText("pier")).toBeNull();
  });
});
