// SPDX-License-Identifier: AGPL-3.0-only
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { versionsFixture as f } from "@/lib/designFixtures";
import { act, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { VersionHistory } from "./VersionHistory";

const refresh = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ refresh, push: vi.fn() }) }));

const show = () =>
  render(
    <I18nProvider locale="en" messages={en}>
      <VersionHistory
        shoot={f.shoot}
        asset={f.asset}
        revisions={f.revisions}
        comments={f.comments}
        annotations={f.annotations}
      />
    </I18nProvider>,
  );

afterEach(() => {
  vi.unstubAllGlobals();
  refresh.mockReset();
});

describe("VersionHistory", () => {
  it("compares the original with the newest version and tells the story of each", () => {
    show();
    expect(screen.getByText("V3 latest")).toBeTruthy();
    expect(screen.getByText(/Comparing\s+V1\s+Original\s+with\s+V3\s+Retouched/)).toBeTruthy();
    expect(screen.getByRole("img", { name: /^V1\s+Original$/ }).getAttribute("src")).toBe(
      "/v1/assets/v6/renditions/preview?revision=1",
    );
    expect(screen.getByRole("img", { name: /^V3\s+Retouched$/ }).getAttribute("src")).toBe(
      "/v1/assets/v6/renditions/preview?revision=3",
    );
    const v3 = screen.getByRole("region", { name: /^V3\s+Retouched$/ });
    expect(within(v3).getByText("Awaiting approval")).toBeTruthy();
    expect(within(v3).getByText("✓ Addresses Leia's comment on V2")).toBeTruthy();
    expect(
      within(screen.getByRole("region", { name: /^V2\s+Cropped tighter$/ })).getByText(
        "Changes requested",
      ),
    ).toBeTruthy();
    const v1 = screen.getByRole("region", { name: /^V1\s+Original$/ });
    expect(within(v1).getByText("Resolved in V2")).toBeTruthy();
    // the history tells the client's requests, not the team's replies
    expect(within(v1).queryByText("Will do.")).toBeNull();
    expect(screen.getByRole("button", { name: /V1\s+Original.*2 comments/ })).toBeTruthy();
    expect(screen.getByLabelText("Mark 1")).toBeTruthy();
    expect(screen.getByRole("link", { name: "Download" }).getAttribute("href")).toBe(
      "/v1/assets/v6/download?revision=3",
    );
  });

  describe("divider with the pointer", () => {
    const open = () => {
      show();
      const divider = screen.getByRole("slider", { name: "Divider between the versions" });
      const picture = divider.parentElement as HTMLElement;
      picture.getBoundingClientRect = () =>
        ({ left: 100, width: 200, top: 0, height: 100, right: 300, bottom: 100 }) as DOMRect;
      picture.setPointerCapture = () => {};
      return { divider, picture };
    };

    it("jumps to the place that is pressed, anywhere on the picture", () => {
      const { divider, picture } = open();
      fireEvent.pointerDown(picture, { clientX: 150, pointerId: 1 });
      expect(divider.getAttribute("aria-valuenow")).toBe("25");
      fireEvent.pointerUp(picture, { clientX: 150, pointerId: 1 });
      fireEvent.pointerDown(picture, { clientX: 280, pointerId: 1 });
      expect(divider.getAttribute("aria-valuenow")).toBe("90");
    });

    it("drags while the pointer is down and stops when it is released", () => {
      const { divider, picture } = open();
      fireEvent.pointerMove(picture, { clientX: 120, pointerId: 1 });
      expect(divider.getAttribute("aria-valuenow")).toBe("50");
      fireEvent.pointerDown(divider, { clientX: 200, pointerId: 1 });
      fireEvent.pointerMove(picture, { clientX: 240, pointerId: 1 });
      expect(divider.getAttribute("aria-valuenow")).toBe("70");
      fireEvent.pointerUp(picture, { clientX: 240, pointerId: 1 });
      fireEvent.pointerMove(picture, { clientX: 110, pointerId: 1 });
      expect(divider.getAttribute("aria-valuenow")).toBe("70");
    });

    it("stays within the picture at both ends and keeps the handle in view", () => {
      const { divider, picture } = open();
      fireEvent.pointerDown(picture, { clientX: 900, pointerId: 1 });
      expect(divider.getAttribute("aria-valuenow")).toBe("100");
      expect(divider.style.left).toMatch(/^clamp\(22px, 100%, (calc\()?100% - 22px\)?\)$/);
      fireEvent.pointerMove(picture, { clientX: -50, pointerId: 1 });
      expect(divider.getAttribute("aria-valuenow")).toBe("0");
      expect(divider.style.left).toMatch(/^clamp\(22px, 0%, (calc\()?100% - 22px\)?\)$/);
    });

    it("lets the pointer end and a cancelled press stop the drag", () => {
      const { divider, picture } = open();
      fireEvent.pointerDown(picture, { clientX: 200, pointerId: 1 });
      fireEvent.pointerCancel(picture, { pointerId: 1 });
      fireEvent.pointerMove(picture, { clientX: 260, pointerId: 1 });
      expect(divider.getAttribute("aria-valuenow")).toBe("50");
    });

    it("selects and drags nothing on the page while the divider is dragged", () => {
      const { picture } = open();
      // the browser's own press-and-move (text selection, dragging the picture away) is refused
      expect(fireEvent.mouseDown(picture, { clientX: 150 })).toBe(false);
      expect(fireEvent.dragStart(picture)).toBe(false);
      expect(document.body.style.userSelect).toBe("");
      fireEvent.pointerDown(picture, { clientX: 150, pointerId: 1 });
      expect(document.body.style.userSelect).toBe("none");
      fireEvent.pointerMove(picture, { clientX: 200, pointerId: 1 });
      expect(document.body.style.userSelect).toBe("none");
      fireEvent.pointerUp(picture, { clientX: 200, pointerId: 1 });
      expect(document.body.style.userSelect).toBe("");
      // a cancelled press gives the page back too
      fireEvent.pointerDown(picture, { clientX: 150, pointerId: 1 });
      fireEvent.pointerCancel(picture, { pointerId: 1 });
      expect(document.body.style.userSelect).toBe("");
    });

    it("ignores a press with the right mouse button", () => {
      const { divider, picture } = open();
      fireEvent.pointerDown(picture, {
        clientX: 260,
        button: 2,
        pointerType: "mouse",
        pointerId: 1,
      });
      expect(divider.getAttribute("aria-valuenow")).toBe("50");
    });
  });

  it("moves the divider with the keys and switches the view", () => {
    show();
    const divider = screen.getByRole("slider", { name: "Divider between the versions" });
    fireEvent.keyDown(divider, { key: "ArrowRight" });
    expect(divider.getAttribute("aria-valuenow")).toBe("52");
    fireEvent.keyDown(divider, { key: "Home" });
    expect(divider.getAttribute("aria-valuenow")).toBe("0");
    fireEvent.click(screen.getByRole("radio", { name: "Single" }));
    expect(screen.queryByRole("slider")).toBeNull();
    expect(screen.getByText(/Showing\s+V3\s+Retouched/)).toBeTruthy();
    fireEvent.click(screen.getByRole("radio", { name: "Side by side" }));
    expect(screen.getAllByRole("img")).toHaveLength(2);
    fireEvent.click(screen.getByRole("button", { name: /V2\s+Cropped tighter/ }));
    expect(
      screen.getByText(/Comparing\s+V1\s+Original\s+with\s+V2\s+Cropped tighter/),
    ).toBeTruthy();
  });

  it("uploads a new version in parts, with the note and the answered comments", async () => {
    const calls: [string, RequestInit | undefined][] = [];
    vi.stubGlobal(
      "fetch",
      vi.fn(async (url: string, init?: RequestInit) => {
        calls.push([url, init]);
        if (url.endsWith("/revisions")) {
          return new Response(
            JSON.stringify({
              revision: {
                number: 4,
                state: "uploading",
                approved: false,
                createdBy: "Han",
                createdAt: "",
              },
              upload: { id: "u1", assetId: "v6", partSize: 4, receivedParts: [], state: "open" },
            }),
            { status: 201 },
          );
        }
        return new Response("{}", { status: 200 });
      }),
    );
    show();
    const file = new File(["0123456789"], "IMG_0406_v4.jpg", { type: "image/jpeg" });
    fireEvent.change(screen.getByLabelText("Choose the edited file"), {
      target: { files: [file] },
    });
    expect(screen.getByText("IMG_0406_v4.jpg is ready to upload")).toBeTruthy();
    fireEvent.change(screen.getByRole("textbox", { name: "What changed? (shown to the client)" }), {
      target: { value: "Warmer sky" },
    });
    fireEvent.click(screen.getByRole("switch", { name: "Notify client about new version" }));
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Upload V4" })));
    const body = JSON.parse(String(calls[0]?.[1]?.body));
    expect(body).toEqual({
      note: "Warmer sky",
      notifyClient: false,
      resolvesCommentIds: [],
      upload: { filename: "IMG_0406_v4.jpg", size: 10, contentType: "image/jpeg" },
    });
    expect(calls.map((c) => c[0])).toEqual([
      "/v1/assets/v6/revisions",
      "/v1/uploads/u1/parts/1",
      "/v1/uploads/u1/parts/2",
      "/v1/uploads/u1/parts/3",
      "/v1/uploads/u1/complete",
    ]);
    expect(screen.getByRole("status").textContent).toBe(
      "Uploaded. V4 appears when it is processed.",
    );
    expect(refresh).toHaveBeenCalled();
  });

  it("keeps the earlier versions to the team when the switch is off, and takes it back if that fails", async () => {
    const f = vi.fn(async () => new Response("{}", { status: 200 }));
    vi.stubGlobal("fetch", f);
    show();
    const toggle = screen.getByRole("switch", {
      name: "Let client see earlier versions",
    }) as HTMLInputElement;
    expect(toggle.checked).toBe(true);
    await act(async () => fireEvent.click(toggle));
    expect(f).toHaveBeenCalledWith(
      "/v1/assets/v6",
      expect.objectContaining({ method: "PATCH", body: '{"earlierVersionsVisible":false}' }),
    );
    expect(toggle.checked).toBe(false);
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => new Response("{}", { status: 500 })),
    );
    await act(async () => fireEvent.click(toggle));
    expect(toggle.checked).toBe(false);
    expect(screen.getByRole("alert").textContent).toBe("The setting was not saved. Try again.");
  });
});
