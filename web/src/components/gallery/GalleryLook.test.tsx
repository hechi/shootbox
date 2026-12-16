// SPDX-License-Identifier: AGPL-3.0-only
import type { ShootLookView } from "@/api/types";
import { createT } from "@/i18n";
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { lookFixture } from "@/lib/designFixtures";
import { act, cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, beforeAll, describe, expect, it, vi } from "vitest";
import { FilterPanel } from "./FilterPanel";
import { GalleryLookEntry } from "./GalleryLook";

const refresh = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ refresh, push: vi.fn() }) }));

beforeAll(() => {
  // jsdom has no <dialog> behavior
  HTMLDialogElement.prototype.showModal = function () {
    this.setAttribute("open", "");
  };
  HTMLDialogElement.prototype.close = function () {
    this.removeAttribute("open");
  };
});

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  refresh.mockClear();
});

const wrap = (ui: React.ReactNode) =>
  render(
    <I18nProvider locale="en" messages={en}>
      {ui}
    </I18nProvider>,
  );

const plain: ShootLookView = { ...lookFixture, look: {} };

type Call = { url: string; method: string; body?: Record<string, unknown> };
/** The server: the look of the shoot; a PUT answers with the look as the server keeps it. */
function server(view: ShootLookView, status = 200) {
  const calls: Call[] = [];
  let look = { ...view.look };
  vi.stubGlobal(
    "fetch",
    vi.fn(async (url: string, init?: RequestInit) => {
      const c: Call = {
        url,
        method: init?.method ?? "GET",
        body: init?.body ? JSON.parse(String(init.body)) : undefined,
      };
      calls.push(c);
      if (status !== 200) return new Response("{}", { status });
      if (c.method === "PUT") {
        look = { ...look };
        for (const [k, v] of Object.entries(c.body ?? {})) {
          if (v === null) delete (look as Record<string, unknown>)[k];
          else (look as Record<string, unknown>)[k] = v;
        }
      }
      return Response.json({ ...view, look });
    }),
  );
  return calls;
}

const open = async (ui: React.ReactNode = <GalleryLookEntry shootId="s1" />) => {
  wrap(ui);
  await act(async () => {
    fireEvent.click(screen.getByRole("button", { name: /Gallery look/ }));
  });
};

describe("the row of the gallery", () => {
  it("is a button that says Custom when the gallery has a look of its own", () => {
    wrap(<GalleryLookEntry shootId="s1" />);
    expect(screen.getByRole("button", { name: "Gallery look" })).toBeInTheDocument();
    expect(screen.queryByText("Custom")).toBeNull();
    cleanup();
    wrap(<GalleryLookEntry shootId="s1" custom />);
    expect(screen.getByRole("button", { name: "Gallery look Custom" })).toBeInTheDocument();
  });

  it("sits under GALLERY in the left panel, only when it is given", () => {
    const panel = (look?: React.ReactNode) =>
      wrap(
        <FilterPanel
          t={createT("en")}
          shootId="s1"
          query={{ filter: { kind: "all" }, sort: "name" }}
          counts={undefined}
          activity={[]}
          look={look}
        />,
      );
    panel();
    expect(screen.queryByRole("heading", { name: "Gallery" })).toBeNull();
    cleanup();
    panel(<GalleryLookEntry shootId="s1" />);
    const section = screen.getByRole("region", { name: "Gallery" });
    expect(within(section).getByRole("heading", { name: "Gallery" })).toBeInTheDocument();
    expect(within(section).getByRole("button", { name: "Gallery look" })).toBeInTheDocument();
  });
});

describe("the dialog", () => {
  it("reads the look of the shoot and says what is the gallery's own and what follows the studio", async () => {
    const calls = server(lookFixture);
    await open();
    expect(calls[0]).toMatchObject({ url: "/v1/shoots/s1/look", method: "GET" });
    const dialog = await screen.findByRole("dialog", { name: "Gallery look" });
    expect(within(dialog).getByText("Summer campaign", { selector: "p" })).toBeInTheDocument();
    expect(within(dialog).getByLabelText("Studio name")).toHaveValue("Han Solo Weddings");
    expect(within(dialog).getByLabelText("Gallery title")).toHaveValue("");
    expect(within(dialog).getByRole("radio", { name: "Maritime" })).toBeChecked();
    expect(within(dialog).getByRole("radio", { name: "Studio default" })).not.toBeChecked();
    // the studio name and the theme are its own; the title, accent, brightness and ICC follow
    expect(within(dialog).getAllByText("Own setting")).toHaveLength(2);
    expect(within(dialog).getByText("Shoot name")).toBeInTheDocument();
    expect(within(dialog).getAllByText("From studio")).toHaveLength(2);
    expect(within(dialog).getByText("From studio: on")).toBeInTheDocument();
    expect(within(dialog).getByText("Now: Dark")).toBeInTheDocument();
    expect(within(dialog).getByLabelText("Background brightness")).toHaveValue("50");
  });

  it("says so when the look cannot be read", async () => {
    server(lookFixture, 500);
    await open();
    expect(await screen.findByText("The look could not be loaded. Try again.")).toBeInTheDocument();
  });

  it("saves only what changed, and a value equal to the studio's goes back to following it", async () => {
    const calls = server(plain);
    const onSaved = vi.fn();
    void onSaved;
    await open(<GalleryLookEntry shootId="s1" />);
    const dialog = await screen.findByRole("dialog");
    fireEvent.change(within(dialog).getByLabelText("Gallery title"), {
      target: { value: "  The Millers " },
    });
    fireEvent.click(within(dialog).getByRole("radio", { name: "Light" }));
    fireEvent.change(within(dialog).getByLabelText("Background brightness"), {
      target: { value: "70" },
    });
    fireEvent.click(within(dialog).getByRole("switch", { name: "Show ICC profile of each photo" }));
    // the studio's accent typed again follows the studio
    fireEvent.change(within(dialog).getByRole("textbox", { name: "Accent color" }), {
      target: { value: "#ffd84d" },
    });
    // the title, the theme and the brightness say so; the ICC switch says it in its note
    expect(within(dialog).getAllByText("Own setting")).toHaveLength(3);
    expect(within(dialog).getByText("Studio setting: on")).toBeInTheDocument();
    await act(async () => {
      fireEvent.click(within(dialog).getByRole("button", { name: "Save changes" }));
    });
    const put = calls.find((c) => c.method === "PUT")!;
    expect(put.url).toBe("/v1/shoots/s1/look");
    expect(put.body).toEqual({
      galleryTitle: "The Millers",
      theme: "light",
      proofingCanvasBrightness: 70,
      showColorProfile: false,
    });
    expect(await within(dialog).findByText("Saved.")).toBeInTheDocument();
    expect(refresh).toHaveBeenCalled();
    // the row now says the gallery has its own look
    expect(screen.getByRole("button", { name: "Gallery look Custom" })).toBeInTheDocument();
    // nothing changed since: Save sends nothing
    calls.length = 0;
    await act(async () => {
      fireEvent.click(within(dialog).getByRole("button", { name: "Save changes" }));
    });
    expect(calls).toHaveLength(0);
  });

  it("takes a field back to the studio with null, and a value equal to the studio's counts as not set", async () => {
    const calls = server(lookFixture);
    await open();
    const dialog = await screen.findByRole("dialog");
    fireEvent.change(within(dialog).getByLabelText("Studio name"), { target: { value: "" } });
    fireEvent.click(within(dialog).getByRole("radio", { name: "Studio default" }));
    // 70 and back to the studio's 50 sends nothing for the brightness
    const slider = within(dialog).getByLabelText("Background brightness");
    fireEvent.change(slider, { target: { value: "70" } });
    fireEvent.change(slider, { target: { value: "50" } });
    await act(async () => {
      fireEvent.click(within(dialog).getByRole("button", { name: "Save changes" }));
    });
    expect(calls.find((c) => c.method === "PUT")!.body).toEqual({ studioName: null, theme: null });
  });

  it("refuses an accent that is not a hex color, and offers the studio accent once one is set", async () => {
    const calls = server(plain);
    await open();
    const dialog = await screen.findByRole("dialog");
    const accent = within(dialog).getByRole("textbox", { name: "Accent color" });
    expect(accent).toHaveValue("#FFD84D");
    expect(within(dialog).getByText("Studio accent")).toBeInTheDocument();
    fireEvent.change(accent, { target: { value: "yellow" } });
    expect(
      within(dialog).getByText("The accent color has to look like #FFD84D."),
    ).toBeInTheDocument();
    expect(within(dialog).getByRole("button", { name: "Save changes" })).toBeDisabled();
    fireEvent.change(accent, { target: { value: "#e5483b" } });
    expect(within(dialog).getByRole("button", { name: "Save changes" })).toBeEnabled();
    fireEvent.click(within(dialog).getByRole("button", { name: "Use studio accent" }));
    expect(accent).toHaveValue("#FFD84D");
    await act(async () => {
      fireEvent.click(within(dialog).getByRole("button", { name: "Save changes" }));
    });
    expect(calls.some((c) => c.method === "PUT")).toBe(false);
  });

  it("resets the whole look to the studio's, to be saved", async () => {
    const calls = server(lookFixture);
    await open();
    const dialog = await screen.findByRole("dialog");
    fireEvent.click(within(dialog).getByRole("button", { name: "Reset to studio look" }));
    expect(within(dialog).getByRole("radio", { name: "Studio default" })).toBeChecked();
    expect(within(dialog).getByLabelText("Studio name")).toHaveValue("");
    expect(within(dialog).getByRole("button", { name: "Reset to studio look" })).toBeDisabled();
    await act(async () => {
      fireEvent.click(within(dialog).getByRole("button", { name: "Save changes" }));
    });
    expect(calls.find((c) => c.method === "PUT")!.body).toEqual({ studioName: null, theme: null });
    expect(screen.queryByText("Custom")).toBeNull();
  });

  it("says when the changes were not saved", async () => {
    server(plain);
    await open();
    const dialog = await screen.findByRole("dialog");
    fireEvent.change(within(dialog).getByLabelText("Gallery title"), { target: { value: "x" } });
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => new Response("{}", { status: 422 })),
    );
    await act(async () => {
      fireEvent.click(within(dialog).getByRole("button", { name: "Save changes" }));
    });
    expect(
      await within(dialog).findByText("The changes were not saved. Try again."),
    ).toBeInTheDocument();
  });

  it("previews the look as it stands, saved or not, and closes with the x", async () => {
    server(lookFixture);
    await open();
    const dialog = await screen.findByRole("dialog");
    const href = () =>
      new URL(
        within(dialog)
          .getByRole("link", { name: /Preview as client/ })
          .getAttribute("href")!,
        "http://x",
      );
    expect(href().searchParams.get("theme")).toBe("maritime");
    expect(href().searchParams.get("studio")).toBe("Han Solo Weddings");
    // the studio's accent, whatever the theme
    expect(href().searchParams.get("accent")).toBe("#FFD84D");
    fireEvent.click(within(dialog).getByRole("radio", { name: "Light" }));
    expect(href().searchParams.get("theme")).toBe("light");
    fireEvent.click(within(dialog).getByRole("button", { name: "Close" }));
    expect(screen.queryByRole("dialog")).toBeNull();
  });
});
