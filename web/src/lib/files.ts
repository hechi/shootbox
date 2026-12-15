// SPDX-License-Identifier: AGPL-3.0-only
import type { Asset, Role } from "@/api/types";
import type { MessageKey, Translate } from "@/i18n";
import type { UploadItem } from "./upload";

/** The team members who may add, rename and remove files: the server's `canManageShoots`. */
export function mayManageFiles(role: Role | undefined): boolean {
  return role === "owner" || role === "admin" || role === "collaborator";
}

/** "IMG_0406.jpg" as the part a person edits and the extension that stays. A name without a dot has none. */
export function splitName(filename: string): { stem: string; ext: string } {
  const dot = filename.lastIndexOf(".");
  if (dot <= 0) return { stem: filename, ext: "" };
  return { stem: filename.slice(0, dot), ext: filename.slice(dot) };
}

export type Picked = { ids: string[]; anchor: string | null };

/**
 * The files picked for the selection bar after a click, as in a file manager: a plain click picks nothing more,
 * Cmd or Ctrl adds or takes away one file, Shift picks every file from the last one clicked. `current` is the
 * file that was selected before the click; the first Cmd click keeps it.
 */
export function pickAfterClick(
  order: string[],
  picked: Picked,
  current: string | null,
  id: string,
  mods: { shift: boolean; toggle: boolean },
): Picked {
  if (!mods.shift && !mods.toggle) return { ids: [], anchor: id };
  const start = picked.ids.length > 0 ? picked.ids : current && current !== id ? [current] : [];
  if (mods.shift) {
    const anchor = picked.anchor ?? current ?? id;
    const from = order.indexOf(anchor);
    const to = order.indexOf(id);
    if (from < 0 || to < 0) return { ids: [...new Set([...start, id])], anchor };
    const range = order.slice(Math.min(from, to), Math.max(from, to) + 1);
    return { ids: order.filter((x) => start.includes(x) || range.includes(x)), anchor };
  }
  const ids = start.includes(id) ? start.filter((x) => x !== id) : [...start, id];
  return { ids: order.filter((x) => ids.includes(x)), anchor: id };
}

/** "a.jpg, b.jpg and c.jpg", or the first three "and 4 more" when there are more. */
export function nameList(t: Translate, names: string[], shown = 3): string {
  if (names.length <= 1) return names[0] ?? "";
  if (names.length <= shown) {
    return t("files.and", { list: names.slice(0, -1).join(", "), last: names.at(-1)! });
  }
  return t("files.removeMore", {
    names: names.slice(0, shown).join(", "),
    count: names.length - shown,
  });
}

/** How far a batch of uploads is: files finished, of all, and the bytes sent in percent. */
export function uploadSummary(items: UploadItem[]): {
  done: number;
  total: number;
  percent: number;
} {
  const size = items.reduce((n, i) => n + i.file.size, 0);
  const sent = items.reduce((n, i) => n + (i.state === "failed" ? i.file.size : i.sent), 0);
  return {
    done: items.filter((i) => i.state === "done").length,
    total: items.length,
    percent: size === 0 ? 100 : Math.floor((sent / size) * 100),
  };
}

/** What one row of the progress card says about its file. */
export function uploadStatus(t: Translate, item: UploadItem, reason: (code?: string) => string) {
  if (item.state === "done") return t("files.ready");
  if (item.state === "failed") return t("files.failed", { reason: reason(item.error) });
  if (item.state === "queued") return t("files.waiting");
  return `${item.file.size === 0 ? 0 : Math.floor((item.sent / item.file.size) * 100)}%`;
}

/** Why one file was refused, in words. */
export function uploadReason(t: Translate, code?: string): string {
  if (code === "http.415" || code?.startsWith("upload.type") || code?.includes("unsupported"))
    return t("new.reason.415");
  if (code === "network" || !code) return t("new.reason.network");
  return t("new.reason.other", { code });
}

/** The message for a refused change of the file info, from the server's field errors. */
export function infoError(codes: string[]): MessageKey {
  if (codes.includes("asset.filename.taken")) return "info.error.taken";
  if (codes.includes("asset.filename.extension")) return "info.error.extension";
  if (codes.some((c) => c.startsWith("asset.filename"))) return "info.error.filename";
  if (codes.some((c) => c.startsWith("asset.caption"))) return "info.error.caption";
  if (codes.some((c) => c.startsWith("asset.tags"))) return "info.error.tags";
  return "info.error.other";
}

const formats: Record<string, string> = {
  "image/jpeg": "JPEG",
  "image/png": "PNG",
  "image/tiff": "TIFF",
  "image/webp": "WebP",
  "image/heic": "HEIC",
  "video/mp4": "MP4",
  "video/quicktime": "MOV",
};

/** "JPEG photo", "MP4 clip", "CR3 photo" for a RAW file the browser has no type for. */
export function typeLabel(t: Translate, asset: Pick<Asset, "kind" | "mimeType" | "filename">) {
  const ext = splitName(asset.filename).ext.slice(1).toUpperCase();
  const format = (asset.mimeType && formats[asset.mimeType]) || ext || "";
  return t(asset.kind === "video" ? "info.video" : "info.photo", { format }).trim();
}

/** "12 Dec 2026, 18:42", the time as the camera wrote it. */
export function formatMoment(iso: string | undefined | null): string {
  if (!iso) return "";
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return "";
  const day = d.toLocaleDateString("en-GB", {
    day: "numeric",
    month: "short",
    year: "numeric",
    timeZone: "UTC",
  });
  const time = d.toLocaleTimeString("en-GB", {
    hour: "2-digit",
    minute: "2-digit",
    timeZone: "UTC",
  });
  return `${day}, ${time}`;
}

/** Tags as the server keeps them: trimmed, no empty ones, no repeats (case does not matter), at most 20. */
export function cleanTags(tags: string[]): string[] {
  const seen = new Set<string>();
  const out: string[] = [];
  for (const raw of tags) {
    const tag = raw.trim();
    const key = tag.toLocaleLowerCase();
    if (!tag || seen.has(key)) continue;
    seen.add(key);
    out.push(tag);
  }
  return out.slice(0, 20);
}
