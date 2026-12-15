// SPDX-License-Identifier: AGPL-3.0-only
import type { Asset } from "@/api/types";
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { act, cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { AddFilesArea, AddFilesButton } from "./AddFiles";
import { AssetGrid } from "./AssetGrid";
import { GalleryViewProvider } from "./GalleryView";
import { RemoveFiles } from "./RemoveFiles";

const refresh = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ push: vi.fn(), refresh }) }));

const wrap = (ui: React.ReactNode) =>
  render(
    <I18nProvider locale="en" messages={en}>
      <GalleryViewProvider>{ui}</GalleryViewProvider>
    </I18nProvider>,
  );

const asset = (i: number): Asset => ({
  id: `a${i}`,
  shootId: "s",
  kind: "photo",
  filename: `IMG_${i}.jpg`,
  state: "ready",
  createdAt: "2026-12-12T10:00:00Z",
});
const page = { items: [1, 2, 3, 4, 5].map(asset) };
const tile = (n: number) => screen.getByRole("button", { name: new RegExp(`^IMG_${n}\\.jpg`) });

/** As a browser does it: the press focuses the file, then the click comes. */
const press = (
  n: number,
  keys: { shiftKey?: boolean; metaKey?: boolean; ctrlKey?: boolean } = {},
) => {
  fireEvent.focus(tile(n));
  fireEvent.click(tile(n), keys);
};

type Call = { url: string; method: string };
function stub(respond: (c: Call) => Response = () => new Response(null, { status: 204 })) {
  const calls: Call[] = [];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string, init?: RequestInit) => {
      const c = { url, method: init?.method ?? "GET" };
      calls.push(c);
      return respond(c);
    }),
  );
  return calls;
}

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  refresh.mockReset();
});

describe("picking several files", () => {
  it("Cmd and Shift click pick files for the bar, a plain click and Escape let them go", () => {
    wrap(<AssetGrid shootId="s" page={page} query="" emptyText="none" canCollect canRemove />);
    press(2);
    expect(screen.queryByRole("toolbar")).toBeNull();
    // Shift picks from the last file clicked, Cmd adds one more
    press(4, { shiftKey: true });
    const bar = screen.getByRole("toolbar", { name: "Selected files" });
    expect(within(bar).getByText("3 selected")).toBeTruthy();
    press(5, { metaKey: true });
    expect(within(bar).getByText("4 selected")).toBeTruthy();
    expect(tile(3).getAttribute("aria-pressed")).toBe("true");
    expect(tile(1).getAttribute("aria-pressed")).toBe("false");
    expect(screen.getByText("Shift or Cmd click to select several. Esc clears.")).toBeTruthy();
    // the download is one ZIP of the picked files
    expect(within(bar).getByRole("link", { name: "Download" }).getAttribute("href")).toBe(
      "/v1/shoots/s/download?assets=a2,a3,a4,a5",
    );
    fireEvent.keyDown(window, { key: "Escape" });
    expect(screen.queryByRole("toolbar")).toBeNull();
    // the first Ctrl click keeps the file that is still selected (IMG_5)
    press(1, { ctrlKey: true });
    press(2, { ctrlKey: true });
    expect(screen.getByText("3 selected")).toBeTruthy();
    press(3);
    expect(screen.queryByRole("toolbar")).toBeNull();
  });

  it("offers only what the person may do", () => {
    wrap(
      <AssetGrid
        shootId="s"
        page={page}
        query=""
        emptyText="none"
        initialSelected="a1"
        initialPicked={["a1", "a2"]}
      />,
    );
    const bar = screen.getByRole("toolbar");
    expect(within(bar).queryByRole("button", { name: "Add to collection" })).toBeNull();
    expect(within(bar).queryByRole("button", { name: "Remove…" })).toBeNull();
    fireEvent.click(within(bar).getByRole("button", { name: "Clear" }));
    expect(screen.queryByRole("toolbar")).toBeNull();
  });

  it("asks before removing, then removes the files and the grid loses them", async () => {
    const calls = stub();
    wrap(
      <AssetGrid
        shootId="s"
        page={page}
        query=""
        emptyText="none"
        canRemove
        initialSelected="a1"
        initialPicked={["a1", "a3"]}
      />,
    );
    fireEvent.click(screen.getByRole("button", { name: "Remove…" }));
    const dialog = screen.getByRole("alertdialog", { name: "Remove 2 files for good?" });
    expect(within(dialog).getByText(/IMG_1\.jpg and IMG_3\.jpg are deleted/)).toBeTruthy();
    expect(within(dialog).getByText("This cannot be undone.")).toBeTruthy();
    // Cancel has the focus, so a stray Enter removes nothing
    expect(document.activeElement).toBe(within(dialog).getByRole("button", { name: "Cancel" }));
    expect(calls).toEqual([]);
    await act(async () => {
      fireEvent.click(within(dialog).getByRole("button", { name: "Remove 2 files" }));
    });
    expect(calls.map((c) => `${c.method} ${c.url}`).sort()).toEqual([
      "DELETE /v1/assets/a1",
      "DELETE /v1/assets/a3",
    ]);
    expect(screen.queryByRole("alertdialog")).toBeNull();
    expect(screen.queryByRole("button", { name: /^IMG_1\.jpg/ })).toBeNull();
    expect(screen.queryByRole("button", { name: /^IMG_3\.jpg/ })).toBeNull();
    expect(tile(2)).toBeTruthy();
    expect(screen.queryByRole("toolbar")).toBeNull();
    expect(refresh).toHaveBeenCalled();
  });
});

describe("RemoveFiles", () => {
  it("keeps the files that could not be removed, and Escape cancels", async () => {
    stub((c) => new Response(null, { status: c.url.endsWith("b") ? 500 : 204 }));
    const onRemoved = vi.fn();
    const onClose = vi.fn();
    wrap(
      <RemoveFiles
        files={[
          { id: "a", filename: "a.jpg" },
          { id: "b", filename: "b.jpg" },
        ]}
        onClose={onClose}
        onRemoved={onRemoved}
      />,
    );
    await act(async () => {
      fireEvent.click(screen.getByRole("button", { name: "Remove 2 files" }));
    });
    expect(onRemoved).toHaveBeenCalledWith(["a"], false);
    expect(screen.getByRole("alert").textContent).toBe("1 could not be removed. Try again.");
    expect(screen.getByRole("alertdialog", { name: "Remove 1 file for good?" })).toBeTruthy();
    fireEvent.keyDown(screen.getByRole("button", { name: "Cancel" }), { key: "Escape" });
    expect(onClose).toHaveBeenCalled();
  });
});

describe("adding files", () => {
  const area = (enabled = true) =>
    wrap(
      <AddFilesArea shootId="s" shootName="Summer campaign" enabled={enabled}>
        <AddFilesButton />
      </AddFilesArea>,
    );

  it("has no button for people who may not add files", () => {
    area(false);
    expect(screen.queryByRole("button", { name: /Add files/ })).toBeNull();
  });

  it("uploads chosen files in parts and shows how far they are", async () => {
    const calls = stub((c) =>
      c.url === "/v1/shoots/s/assets"
        ? new Response(JSON.stringify({ id: "u1", partSize: 1_000_000 }), { status: 201 })
        : new Response("{}", { status: 200 }),
    );
    area();
    const input = screen.getByLabelText("Choose files to add to the shoot") as HTMLInputElement;
    const file = new File([new Uint8Array(10)], "IMG_0501.jpg", { type: "image/jpeg" });
    await act(async () => {
      fireEvent.change(input, { target: { files: [file] } });
    });
    expect(calls.map((c) => `${c.method} ${c.url}`)).toEqual([
      "POST /v1/shoots/s/assets",
      "PUT /v1/uploads/u1/parts/1",
      "POST /v1/uploads/u1/complete",
    ]);
    const card = screen.getByRole("region", { name: "Choose files to add to the shoot" });
    expect(within(card).getByText("Added 1 file")).toBeTruthy();
    expect(within(card).getByText("1 of 1 · 100%")).toBeTruthy();
    expect(within(card).getByText("Ready")).toBeTruthy();
  });

  it("shows the drop zone while files are dragged over the gallery", () => {
    area();
    const zone = screen.getByRole("button", { name: /Add files/ }).parentElement!;
    const files = { types: ["Files"], dropEffect: "none" };
    fireEvent.dragEnter(zone, { dataTransfer: files });
    expect(screen.getByText("Drop to add the files to Summer campaign")).toBeTruthy();
    fireEvent.dragLeave(zone, { dataTransfer: files });
    expect(screen.queryByText("Drop to add the files to Summer campaign")).toBeNull();
    // a dragged text is not a file
    fireEvent.dragEnter(zone, { dataTransfer: { types: ["text/plain"] } });
    expect(screen.queryByText(/Drop to add/)).toBeNull();
  });
});
