// SPDX-License-Identifier: AGPL-3.0-only

export type UploadState = "queued" | "uploading" | "done" | "failed";

export type UploadItem = {
  id: number;
  file: File;
  state: UploadState;
  /** Bytes the server has. */
  sent: number;
  /** A message key for a failure, or the code the server gave. */
  error?: string;
};

/** Uploads as plain data, for design checks: a page made on the server cannot hand over files. */
export type UploadPreset = {
  over: boolean;
  items: { name: string; size: number; state: UploadState; sent: number }[];
};

/** The upload items of a preset, with empty files of the given sizes. */
export function presetItems(preset: UploadPreset): UploadItem[] {
  return preset.items.map((i, n) => ({
    id: -(n + 1),
    file: new File([new Uint8Array(i.size)], i.name),
    state: i.state,
    sent: i.sent,
  }));
}

type Deps = {
  fetch: typeof fetch;
  /** Waits before a part is tried again. */
  sleep?: (ms: number) => Promise<void>;
  onProgress?: (sent: number) => void;
};

const TRIES = 4;
const BACKOFF_MS = 600;

/** The type the browser knows, or a plain "binary" for what it does not (RAW files). The server checks the bytes. */
export function contentTypeOf(file: File): string {
  return file.type || "application/octet-stream";
}

async function problemCode(res: Response): Promise<string> {
  const body = (await res.json().catch(() => ({}))) as { code?: string };
  return body.code ?? `http.${res.status}`;
}

/** A failed upload, with what the server said. */
export class UploadError extends Error {
  constructor(
    readonly code: string,
    readonly retry: boolean,
  ) {
    super(code);
  }
}

async function sendPart(url: string, body: Blob, deps: Deps): Promise<void> {
  const sleep = deps.sleep ?? ((ms: number) => new Promise<void>((r) => setTimeout(r, ms)));
  let last = "network";
  for (let attempt = 0; attempt < TRIES; attempt++) {
    if (attempt > 0) await sleep(BACKOFF_MS * 2 ** (attempt - 1));
    try {
      const res = await deps.fetch(url, {
        method: "PUT",
        headers: { "content-type": "application/octet-stream" },
        body,
      });
      if (res.ok) return;
      last = await problemCode(res);
      // a refused part will be refused again; a broken connection or a busy server may not be
      if (res.status < 500 && res.status !== 408 && res.status !== 429)
        throw new UploadError(last, false);
    } catch (e) {
      if (e instanceof UploadError) throw e;
      last = "network";
    }
  }
  throw new UploadError(last, true);
}

/**
 * Sends one file to a shoot in parts: starts the upload, sends each part (a part that fails is tried again a few
 * times, so a dropped connection costs one part and not the file) and completes it.
 */
export async function uploadFile(shootId: string, file: File, deps: Deps): Promise<void> {
  const start = await deps.fetch(`/v1/shoots/${shootId}/assets`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify({
      filename: file.name,
      size: file.size,
      contentType: contentTypeOf(file),
    }),
  });
  if (!start.ok) throw new UploadError(await problemCode(start), false);
  const upload = (await start.json()) as { id: string; partSize: number };
  let sent = 0;
  for (let from = 0, n = 1; from < file.size; from += upload.partSize, n++) {
    const to = Math.min(file.size, from + upload.partSize);
    await sendPart(`/v1/uploads/${upload.id}/parts/${n}`, file.slice(from, to), deps);
    sent = to;
    deps.onProgress?.(sent);
  }
  const done = await deps.fetch(`/v1/uploads/${upload.id}/complete`, { method: "POST" });
  if (!done.ok) throw new UploadError(await problemCode(done), false);
  deps.onProgress?.(file.size);
}

/** Runs `work` for every item, `limit` at a time, and never throws: the work reports its own failures. */
export async function runPool<T>(
  items: T[],
  limit: number,
  work: (item: T) => Promise<void>,
): Promise<void> {
  let next = 0;
  const lane = async () => {
    while (next < items.length) {
      const item = items[next++]!;
      await work(item);
    }
  };
  await Promise.all(Array.from({ length: Math.min(limit, items.length) }, lane));
}

// ---- what a drop or a choice holds ----

type FileEntry = {
  isFile: true;
  isDirectory: false;
  name: string;
  file(cb: (f: File) => void, err: (e: unknown) => void): void;
};
type DirEntry = {
  isFile: false;
  isDirectory: true;
  name: string;
  createReader(): { readEntries(cb: (e: Entry[]) => void, err: (e: unknown) => void): void };
};
export type Entry = FileEntry | DirEntry;

/** Hidden files such as .DS_Store are left out. */
export const isWanted = (name: string) => !name.startsWith(".");

/** All the files below an entry: a folder is read to the end, in the batches the browser gives. */
export async function filesOf(entry: Entry, depth = 0): Promise<File[]> {
  if (!isWanted(entry.name)) return [];
  if (entry.isFile) {
    const file = await new Promise<File>((ok, fail) => entry.file(ok, fail));
    return [file];
  }
  if (depth > 20) return [];
  const reader = entry.createReader();
  const out: File[] = [];
  for (;;) {
    const batch = await new Promise<Entry[]>((ok, fail) => reader.readEntries(ok, fail));
    if (batch.length === 0) break;
    for (const child of batch) out.push(...(await filesOf(child, depth + 1)));
  }
  return out;
}

/** The files of a drop, folders included. Falls back to the plain file list where the browser has no folders. */
export async function filesFromDrop(data: DataTransfer): Promise<File[]> {
  const entries = [...data.items]
    .filter((i) => i.kind === "file")
    .map((i) => (i.webkitGetAsEntry?.() ?? null) as Entry | null);
  if (entries.length > 0 && entries.every(Boolean)) {
    return (await Promise.all(entries.map((e) => filesOf(e!)))).flat();
  }
  return [...data.files].filter((f) => isWanted(f.name));
}
