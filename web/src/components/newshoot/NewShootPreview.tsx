// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { UploadItem } from "@/lib/upload";
import { NewShoot } from "./NewShoot";

function fake(name: string, size: number): File {
  const file = new File([new Uint8Array(1)], name);
  Object.defineProperty(file, "size", { value: size });
  return file;
}

/** The new shoot page in the state of the reference screen 04: 4 of 124 files up. */
export function NewShootPreview() {
  const mb = 1_000_000;
  const done = ["IMG_0798.CR3", "IMG_0799.CR3", "IMG_0800.CR3", "IMG_0801.CR3"];
  const sizes = [41, 40, 43, 42];
  const items: UploadItem[] = [
    ...done.map((n, i): UploadItem => ({
      id: i + 1,
      file: fake(n, sizes[i]! * mb),
      state: "done",
      sent: sizes[i]! * mb,
    })),
    { id: 5, file: fake("IMG_0802.CR3", 44 * mb), state: "uploading", sent: 28 * mb },
    { id: 6, file: fake("IMG_0803.CR3", 41 * mb), state: "uploading", sent: 12 * mb },
    { id: 7, file: fake("CLIP_0004.MOV", 1_200 * mb), state: "uploading", sent: 109 * mb },
    ...Array.from({ length: 117 }, (_, i): UploadItem => ({
      id: 8 + i,
      file: fake(`IMG_${String(805 + i).padStart(4, "0")}.CR3`, 40 * mb),
      state: "queued",
      sent: 0,
    })),
  ];
  return (
    <NewShoot
      preset={{
        items,
        phase: "form",
        shootId: "x",
        name: "Autumn lookbook",
        client: "Naboo Couture",
      }}
    />
  );
}
