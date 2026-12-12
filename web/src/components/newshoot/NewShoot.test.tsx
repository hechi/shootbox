// SPDX-License-Identifier: AGPL-3.0-only
import { en } from "@/i18n/en";
import { I18nProvider } from "@/i18n/provider";
import { act, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import { NewShoot } from "./NewShoot";

const push = vi.fn();
vi.mock("next/navigation", () => ({ useRouter: () => ({ push, refresh: vi.fn() }) }));

const show = () =>
  render(
    <I18nProvider locale="en" messages={en}>
      <NewShoot />
    </I18nProvider>,
  );

type Call = [string, RequestInit | undefined];
const fakeServer = (failFor: string[] = []) => {
  const calls: Call[] = [];
  const fetch = vi.fn(async (url: string, init?: RequestInit) => {
    calls.push([url, init]);
    const body = init?.body && typeof init.body === "string" ? JSON.parse(init.body) : {};
    if (url === "/v1/shoots")
      return new Response(JSON.stringify({ id: "s1", name: body.name }), { status: 201 });
    if (url.endsWith("/shares")) return new Response(JSON.stringify({ id: "l1" }), { status: 201 });
    if (url.endsWith("/assets")) {
      if (failFor.includes(body.filename))
        return new Response(JSON.stringify({ code: "upload.type_unsupported" }), { status: 415 });
      return new Response(JSON.stringify({ id: `u-${body.filename}`, partSize: 100 }), {
        status: 201,
      });
    }
    return new Response("{}", { status: url.endsWith("/complete") ? 202 : 200 });
  });
  vi.stubGlobal("fetch", fetch);
  return calls;
};

const pick = (...names: string[]) =>
  fireEvent.change(screen.getByLabelText("Choose the files to upload"), {
    target: { files: names.map((n) => new File([new Uint8Array(10)], n, { type: "image/jpeg" })) },
  });

afterEach(() => {
  vi.unstubAllGlobals();
  push.mockReset();
});

describe("NewShoot", () => {
  it("needs a name before the shoot can be made", () => {
    show();
    expect(
      (screen.getByRole("button", { name: "Create shoot" }) as HTMLButtonElement).disabled,
    ).toBe(true);
    fireEvent.change(screen.getByLabelText("Shoot name"), { target: { value: "Autumn" } });
    expect(
      (screen.getByRole("button", { name: "Create shoot" }) as HTMLButtonElement).disabled,
    ).toBe(false);
  });

  it("makes the shoot with its mode and client, and goes to it when it has no files", async () => {
    const calls = fakeServer();
    show();
    fireEvent.change(screen.getByLabelText("Shoot name"), {
      target: { value: " Autumn lookbook " },
    });
    fireEvent.change(screen.getByLabelText("Client"), { target: { value: "Naboo Couture" } });
    fireEvent.click(screen.getByRole("radio", { name: /Presentation/ }));
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Create shoot" })));
    expect(JSON.parse(String(calls[0]?.[1]?.body))).toEqual({
      name: "Autumn lookbook",
      mode: "presentation",
      clientName: "Naboo Couture",
    });
    expect(push).toHaveBeenCalledWith("/shoots/s1");
  });

  it("asks for a password and makes a protected link", async () => {
    const calls = fakeServer();
    show();
    fireEvent.change(screen.getByLabelText("Shoot name"), { target: { value: "Locked" } });
    fireEvent.click(screen.getByRole("switch", { name: "Protect with password" }));
    fireEvent.change(screen.getByLabelText("Password for the link"), {
      target: { value: "secret1" },
    });
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Create shoot" })));
    expect(calls[1]?.[0]).toBe("/v1/shoots/s1/shares");
    expect(JSON.parse(String(calls[1]?.[1]?.body))).toEqual({
      role: "client",
      password: "secret1",
    });
  });

  it("sends the chosen files once the shoot exists, and opens the shoot when all are up", async () => {
    const calls = fakeServer();
    show();
    pick("IMG_1.jpg", "IMG_2.jpg");
    expect(
      screen.getByText("2 files ready. They are sent when the shoot is created."),
    ).toBeTruthy();
    fireEvent.change(screen.getByLabelText("Shoot name"), { target: { value: "Autumn" } });
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Create shoot" })));
    const uploads = calls.filter((c) => c[0] === "/v1/shoots/s1/assets");
    expect(uploads.map((c) => JSON.parse(String(c[1]?.body)).filename).sort()).toEqual([
      "IMG_1.jpg",
      "IMG_2.jpg",
    ]);
    expect(calls.filter((c) => c[0].endsWith("/complete"))).toHaveLength(2);
    expect(push).toHaveBeenCalledWith("/shoots/s1");
  });

  it("keeps the page when a file failed and says why", async () => {
    fakeServer(["bad.exe"]);
    show();
    pick("good.jpg", "bad.exe");
    fireEvent.change(screen.getByLabelText("Shoot name"), { target: { value: "Mixed" } });
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Create shoot" })));
    expect(push).not.toHaveBeenCalled();
    expect(screen.getByText("Not uploaded: this kind of file is not accepted")).toBeTruthy();
    expect(screen.getByText("1 file failed")).toBeTruthy();
    expect(screen.getByRole("link", { name: "Open the shoot" }).getAttribute("href")).toBe(
      "/shoots/s1",
    );
  });

  it("says when the shoot could not be made and lets the person try again", async () => {
    vi.stubGlobal(
      "fetch",
      vi.fn(async () => new Response("{}", { status: 422 })),
    );
    show();
    fireEvent.change(screen.getByLabelText("Shoot name"), { target: { value: "x" } });
    await act(async () => fireEvent.click(screen.getByRole("button", { name: "Create shoot" })));
    expect(screen.getByRole("alert").textContent).toBe(
      "The shoot could not be created. Check the name and try again.",
    );
    expect(
      (screen.getByRole("button", { name: "Create shoot" }) as HTMLButtonElement).disabled,
    ).toBe(false);
  });
});
