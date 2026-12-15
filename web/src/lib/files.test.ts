// SPDX-License-Identifier: AGPL-3.0-only
import { createT } from "@/i18n";
import { describe, expect, it } from "vitest";
import {
  cleanTags,
  formatMoment,
  infoError,
  mayManageFiles,
  nameList,
  pickAfterClick,
  splitName,
  typeLabel,
  uploadReason,
  uploadStatus,
  uploadSummary,
} from "./files";
import type { UploadItem } from "./upload";

const t = createT("en");
const order = ["a1", "a2", "a3", "a4", "a5"];
const plain = { shift: false, toggle: false };
const cmd = { shift: false, toggle: true };
const shift = { shift: true, toggle: false };

describe("mayManageFiles", () => {
  it("lets the team members who manage shoots add, rename and remove files", () => {
    expect(["owner", "admin", "collaborator"].every((r) => mayManageFiles(r as never))).toBe(true);
    expect(mayManageFiles("client")).toBe(false);
    expect(mayManageFiles(undefined)).toBe(false);
  });
});

describe("splitName", () => {
  it("keeps the last extension apart and leaves names without one whole", () => {
    expect(splitName("IMG_0406.jpg")).toEqual({ stem: "IMG_0406", ext: ".jpg" });
    expect(splitName("pier.final.CR3")).toEqual({ stem: "pier.final", ext: ".CR3" });
    expect(splitName("README")).toEqual({ stem: "README", ext: "" });
    expect(splitName(".hidden")).toEqual({ stem: ".hidden", ext: "" });
  });
});

describe("pickAfterClick", () => {
  const none = { ids: [], anchor: null };
  it("a plain click picks nothing more and lets go of the others", () => {
    expect(pickAfterClick(order, { ids: ["a1", "a2"], anchor: "a1" }, "a2", "a4", plain)).toEqual({
      ids: [],
      anchor: "a4",
    });
  });
  it("the first Cmd click keeps the file that was selected, later ones add or take away one", () => {
    const one = pickAfterClick(order, none, "a2", "a4", cmd);
    expect(one.ids).toEqual(["a2", "a4"]);
    const two = pickAfterClick(order, one, "a4", "a1", cmd);
    expect(two.ids).toEqual(["a1", "a2", "a4"]);
    expect(pickAfterClick(order, two, "a1", "a2", cmd).ids).toEqual(["a1", "a4"]);
  });
  it("Shift picks the files from the last one clicked, in the grid's order", () => {
    expect(pickAfterClick(order, none, "a2", "a4", shift).ids).toEqual(["a2", "a3", "a4"]);
    const cmdFirst = pickAfterClick(order, none, "a1", "a5", cmd);
    expect(pickAfterClick(order, cmdFirst, "a5", "a3", shift).ids).toEqual([
      "a1",
      "a3",
      "a4",
      "a5",
    ]);
  });
  it("Cmd on the only selected file picks just that one", () => {
    expect(pickAfterClick(order, none, "a3", "a3", cmd).ids).toEqual(["a3"]);
  });
});

describe("nameList", () => {
  it("names up to three files and counts the rest", () => {
    expect(nameList(t, ["a.jpg"])).toBe("a.jpg");
    expect(nameList(t, ["a.jpg", "b.jpg", "c.jpg"])).toBe("a.jpg, b.jpg and c.jpg");
    expect(nameList(t, ["a", "b", "c", "d", "e"])).toBe("a, b, c and 2 more");
  });
});

describe("uploads", () => {
  const item = (state: UploadItem["state"], sent: number, error?: string): UploadItem => ({
    id: 1,
    file: new File([new Uint8Array(1000)], "x.jpg"),
    state,
    sent,
    error,
  });
  it("sums up how far a batch is; a failed file counts as finished for the bar", () => {
    const items = [
      item("done", 1000),
      item("done", 1000),
      item("uploading", 480),
      item("queued", 0),
    ];
    expect(uploadSummary(items)).toEqual({ done: 2, total: 4, percent: 62 });
    expect(uploadSummary([item("failed", 10)]).percent).toBe(100);
    expect(uploadSummary([]).percent).toBe(100);
  });
  it("says for each file where it stands", () => {
    const reason = (code?: string) => uploadReason(t, code);
    expect(uploadStatus(t, item("done", 1000), reason)).toBe("Ready");
    expect(uploadStatus(t, item("queued", 0), reason)).toBe("Waiting");
    expect(uploadStatus(t, item("uploading", 480), reason)).toBe("48%");
    expect(uploadStatus(t, item("failed", 0, "http.415"), reason)).toBe(
      "Failed: this kind of file is not accepted",
    );
  });
});

describe("infoError", () => {
  it("turns the server's field errors into one message", () => {
    expect(infoError(["validation", "asset.filename.taken"])).toBe("info.error.taken");
    expect(infoError(["asset.filename.extension"])).toBe("info.error.extension");
    expect(infoError(["asset.filename.invalid"])).toBe("info.error.filename");
    expect(infoError(["asset.caption.too_long"])).toBe("info.error.caption");
    expect(infoError(["asset.tags.too_many"])).toBe("info.error.tags");
    expect(infoError(["http.500"])).toBe("info.error.other");
  });
});

describe("details", () => {
  it("names the kind of file, also a RAW file the browser has no type for", () => {
    expect(typeLabel(t, { kind: "photo", mimeType: "image/jpeg", filename: "a.jpg" })).toBe(
      "JPEG photo",
    );
    expect(typeLabel(t, { kind: "photo", filename: "a.cr3" })).toBe("CR3 photo");
    expect(typeLabel(t, { kind: "video", mimeType: "video/mp4", filename: "a.mp4" })).toBe(
      "MP4 clip",
    );
  });
  it("writes the time a photo was taken as the camera did", () => {
    expect(formatMoment("2026-12-12T18:42:00Z")).toBe("12 Dec 2026, 18:42");
    expect(formatMoment(undefined)).toBe("");
    expect(formatMoment("nonsense")).toBe("");
  });
  it("cleans tags as the server does", () => {
    expect(cleanTags([" pier ", "Pier", "", "sunset"])).toEqual(["pier", "sunset"]);
    expect(cleanTags(Array.from({ length: 25 }, (_, i) => `t${i}`))).toHaveLength(20);
  });
});
