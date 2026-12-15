// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import { useT } from "@/i18n/provider";
import { uploadReason, uploadStatus, uploadSummary } from "@/lib/files";
import {
  filesFromDrop,
  isWanted,
  runPool,
  uploadFile,
  UploadError,
  presetItems,
  type UploadItem,
  type UploadPreset,
} from "@/lib/upload";
import { useRouter } from "next/navigation";
import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useRef,
  useState,
  type DragEvent,
  type ReactNode,
} from "react";
import styles from "./Files.module.css";

const LANES = 3;
/** How long the card stays after everything went up, so the person sees that it did. */
const LINGER_MS = 4000;

type Ctx = { enabled: boolean; choose: () => void };
const FilesContext = createContext<Ctx>({ enabled: false, choose: () => {} });

let nextId = 1;

/**
 * Adding files to a shoot that exists (screens 05 and 37): the "Add files" button, a drop on the gallery, and the
 * card that shows how far the uploads are. They go on while the person keeps working; the grid loads again as
 * files come in.
 */
export function AddFilesArea({
  shootId,
  shootName,
  enabled,
  children,
  preset,
}: {
  shootId: string;
  shootName: string;
  /** The person may add files. */
  enabled: boolean;
  children: ReactNode;
  /** For design checks (screen 37): files on their way, and the drop zone shown. */
  preset?: UploadPreset;
}) {
  const t = useT();
  const router = useRouter();
  const [items, setItems] = useState<UploadItem[]>(() => (preset ? presetItems(preset) : []));
  const [over, setOver] = useState(preset?.over ?? false);
  const input = useRef<HTMLInputElement>(null);
  const depth = useRef(0);
  const running = useRef(0);
  const [busy, setBusy] = useState(false);
  const refresh = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);

  const patch = (id: number, change: Partial<UploadItem>) =>
    setItems((list) => list.map((i) => (i.id === id ? { ...i, ...change } : i)));

  // the grid shows a new file once it is up, at most about once a second
  const showNew = useCallback(() => {
    if (refresh.current) return;
    refresh.current = setTimeout(() => {
      refresh.current = undefined;
      router.refresh();
    }, 800);
  }, [router]);
  useEffect(() => () => clearTimeout(refresh.current), []);

  const add = (files: File[]) => {
    const fresh = files
      .filter((f) => isWanted(f.name) && f.size > 0)
      .map((file): UploadItem => ({ id: nextId++, file, state: "queued", sent: 0 }));
    if (fresh.length === 0) return;
    // a finished batch makes room for the new one
    setItems((list) => [
      ...(running.current === 0 ? list.filter((i) => i.state === "failed") : list),
      ...fresh,
    ]);
    running.current += 1;
    setBusy(true);
    void runPool(fresh, LANES, async (item) => {
      patch(item.id, { state: "uploading", sent: 0 });
      try {
        await uploadFile(shootId, item.file, {
          fetch: (url, init) => fetch(url, init),
          onProgress: (sent) => patch(item.id, { sent }),
        });
        patch(item.id, { state: "done", sent: item.file.size });
        showNew();
      } catch (e) {
        patch(item.id, { state: "failed", error: e instanceof UploadError ? e.code : "network" });
      }
    }).then(() => {
      running.current -= 1;
      if (running.current === 0) setBusy(false);
    });
  };

  // leaving the page stops the uploads: ask first
  useEffect(() => {
    if (!busy) return;
    const stop = (e: BeforeUnloadEvent) => e.preventDefault();
    window.addEventListener("beforeunload", stop);
    return () => window.removeEventListener("beforeunload", stop);
  }, [busy]);

  // when all went up, the card goes after a moment; failures stay until the person closes it
  const failed = items.some((i) => i.state === "failed");
  useEffect(() => {
    if (preset || busy || failed || items.length === 0) return;
    const id = setTimeout(() => setItems([]), LINGER_MS);
    return () => clearTimeout(id);
  }, [preset, busy, failed, items.length]);

  const hasFiles = (e: DragEvent) => [...e.dataTransfer.types].includes("Files");
  const drag = enabled
    ? {
        onDragEnter: (e: DragEvent) => {
          if (!hasFiles(e)) return;
          e.preventDefault();
          depth.current += 1;
          setOver(true);
        },
        onDragOver: (e: DragEvent) => {
          if (!hasFiles(e)) return;
          e.preventDefault();
          e.dataTransfer.dropEffect = "copy";
        },
        onDragLeave: (e: DragEvent) => {
          if (!hasFiles(e)) return;
          depth.current = Math.max(0, depth.current - 1);
          if (depth.current === 0) setOver(false);
        },
        onDrop: async (e: DragEvent) => {
          if (!hasFiles(e)) return;
          e.preventDefault();
          depth.current = 0;
          setOver(false);
          add(await filesFromDrop(e.dataTransfer));
        },
      }
    : {};

  const summary = uploadSummary(items);
  return (
    <FilesContext.Provider value={{ enabled, choose: () => input.current?.click() }}>
      <div className={styles.area} {...drag}>
        {children}
        {enabled ? (
          <input
            ref={input}
            type="file"
            multiple
            hidden
            aria-label={t("files.addLabel")}
            onChange={(e) => {
              add([...(e.currentTarget.files ?? [])]);
              e.currentTarget.value = "";
            }}
          />
        ) : null}
        {over ? (
          <div className={styles.drop} aria-hidden="true">
            <p className={styles.dropTitle}>{t("files.drop", { shoot: shootName })}</p>
            <p className={styles.dropHint}>{t("files.dropHint")}</p>
          </div>
        ) : null}
      </div>
      {items.length > 0 ? (
        <section className={styles.progress} aria-label={t("files.addLabel")} aria-live="polite">
          <header className={styles.progressHead}>
            <h2 className={styles.progressTitle}>
              {t.plural(busy || preset ? "files.adding" : "files.added", summary.total)}
            </h2>
            <span className={styles.progressCount}>{t("files.progress", summary)}</span>
            {!busy && failed && !preset ? (
              <button
                type="button"
                className={styles.progressClose}
                aria-label={t("files.closeProgress")}
                onClick={() => setItems([])}
              >
                ×
              </button>
            ) : null}
          </header>
          <ul className={styles.rows}>
            {items.map((i) => (
              <li key={i.id} className={`${styles.row} ${i.state === "failed" ? styles.bad : ""}`}>
                <span className={styles.rowName}>{i.file.name}</span>
                <span className={styles.rowState}>
                  {uploadStatus(t, i, (code) => uploadReason(t, code))}
                </span>
              </li>
            ))}
          </ul>
          <div className={styles.bar} aria-hidden="true">
            <span className={styles.barFill} style={{ width: `${summary.percent}%` }} />
          </div>
        </section>
      ) : null}
    </FilesContext.Provider>
  );
}

/** The "+ Add files" button of the gallery's bar. Without the right to add files there is none. */
export function AddFilesButton({ className }: { className?: string }) {
  const t = useT();
  const { enabled, choose } = useContext(FilesContext);
  if (!enabled) return null;
  return (
    <button type="button" className={className} onClick={choose}>
      <span aria-hidden="true">+&nbsp;&nbsp;</span>
      {t("files.add")}
    </button>
  );
}
