// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { Annotation, Asset, Comment, Revision, Upload } from "@/api/types";
import { useT } from "@/i18n/provider";
import { aspectOf, shortName } from "@/lib/lightbox";
import {
  addressesText,
  dayMonth,
  latestReady,
  openClientComments,
  parts,
  statusOf,
  versionByline,
  versionName,
  type VersionStatus,
} from "@/lib/versions";
import { Annotations } from "@/components/lightbox/Annotations";
import Link from "next/link";
import { useRouter } from "next/navigation";
import {
  useEffect,
  useRef,
  useState,
  type CSSProperties,
  type DragEvent,
  type KeyboardEvent,
  type MouseEvent,
  type PointerEvent,
} from "react";
import styles from "./VersionHistory.module.css";

type Mode = "slider" | "side" | "single";
type Stage =
  | { kind: "idle" }
  | { kind: "staged"; file: File }
  | { kind: "uploading"; percent: number }
  | { kind: "waiting"; number: number }
  | { kind: "failed"; reason: string };

/**
 * The versions of one file for the photographer (screen 13): compare two of them with a slider, side by side or
 * alone, read what was asked and answered on each, and upload the next one.
 */
export function VersionHistory({
  shoot,
  asset,
  revisions,
  comments,
  annotations,
  gradients,
}: {
  shoot: { id: string; name: string };
  asset: Asset;
  revisions: Revision[];
  comments: Comment[];
  annotations: Annotation[];
  /** Fixed pictures for design checks, by version number. */
  gradients?: Record<number, [string, string]>;
}) {
  const t = useT();
  const router = useRouter();
  const sorted = [...revisions].sort((a, b) => a.number - b.number);
  const latest = latestReady(revisions);
  const first = sorted[0];
  const [mode, setMode] = useState<Mode>("slider");
  const [rightNumber, setRightNumber] = useState(latest?.number ?? 1);
  const [split, setSplit] = useState(50);
  const [note, setNote] = useState("");
  const [notify, setNotify] = useState(true);
  const [stage, setStage] = useState<Stage>({ kind: "idle" });
  const [dragging, setDragging] = useState(false);
  const [earlier, setEarlier] = useState(asset.earlierVersionsVisible !== false);
  const [settingError, setSettingError] = useState<string | null>(null);

  const changeEarlier = async (visible: boolean) => {
    setEarlier(visible);
    setSettingError(null);
    const res = await fetch(`/v1/assets/${asset.id}`, {
      method: "PATCH",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ earlierVersionsVisible: visible }),
    }).catch(() => null);
    if (!res?.ok) {
      setEarlier(!visible);
      setSettingError(t("versions.settingFailed"));
    }
  };
  const fileInput = useRef<HTMLInputElement>(null);
  const noteInput = useRef<HTMLInputElement>(null);
  const box = useRef<HTMLDivElement>(null);

  const right = sorted.find((r) => r.number === rightNumber) ?? latest ?? first;
  const left = first;
  const nextNumber = (sorted[sorted.length - 1]?.number ?? 0) + 1;
  const single = mode === "single" || !left || !right || left.number === right.number;

  // a new version arrived: wait for it, then show it
  useEffect(() => {
    if (stage.kind !== "waiting") return;
    const ready = revisions.find((r) => r.number === stage.number && r.state === "ready");
    if (ready) {
      /* eslint-disable react-hooks/set-state-in-effect -- follows what the server reports */
      setRightNumber(ready.number);
      setStage({ kind: "idle" });
      /* eslint-enable react-hooks/set-state-in-effect */
      return;
    }
    const timer = setInterval(() => router.refresh(), 1500);
    return () => clearInterval(timer);
  }, [stage, revisions, router]);

  const picture = (r: Revision | undefined, cls: string | undefined) => {
    if (!r) return null;
    const g = gradients?.[r.number];
    if (g)
      return <div className={cls} style={{ background: `linear-gradient(${g[0]}, ${g[1]})` }} />;
    return (
      // eslint-disable-next-line @next/next/no-img-element -- the address is a redirect to a signed link
      <img
        className={cls}
        src={`/v1/assets/${asset.id}/renditions/preview?revision=${r.number}`}
        alt={versionName(t, r)}
      />
    );
  };

  const leftAnnotations = annotations.filter(
    (a) => (a.revision ?? 1) === (single ? right?.number : left?.number),
  );

  const scrubbing = useRef(false);
  const handle = useRef<HTMLDivElement>(null);

  // leaving the page in the middle of a drag must not leave the page unselectable
  useEffect(
    () => () => {
      document.body.style.userSelect = "";
    },
    [],
  );

  const moveSplit = (clientX: number) => {
    const rect = box.current?.getBoundingClientRect();
    if (!rect || rect.width === 0) return;
    setSplit(Math.min(100, Math.max(0, ((clientX - rect.left) / rect.width) * 100)));
  };

  // While the divider is dragged nothing on the page may be selected or dragged along, also where the
  // pointer leaves the picture.
  const holdSelection = (on: boolean) => {
    document.body.style.userSelect = on ? "none" : "";
    if (on) window.getSelection()?.removeAllRanges();
  };
  const stopScrub = () => {
    scrubbing.current = false;
    holdSelection(false);
  };

  // A press anywhere on the picture jumps the divider there; keep the button down to drag it.
  const scrub = {
    onPointerDown: (e: PointerEvent<HTMLDivElement>) => {
      if (e.pointerType === "mouse" && e.button !== 0) return;
      scrubbing.current = true;
      holdSelection(true);
      e.currentTarget.setPointerCapture?.(e.pointerId);
      handle.current?.focus({ preventScroll: true });
      moveSplit(e.clientX);
    },
    onPointerMove: (e: PointerEvent<HTMLDivElement>) => {
      if (scrubbing.current) moveSplit(e.clientX);
    },
    onPointerUp: stopScrub,
    onPointerCancel: stopScrub,
    onLostPointerCapture: stopScrub,
    // the browser starts a text selection or drags the picture away on a press and move
    onMouseDown: (e: MouseEvent<HTMLDivElement>) => e.preventDefault(),
    onDragStart: (e: DragEvent<HTMLDivElement>) => e.preventDefault(),
  };

  const onSplitKey = (e: KeyboardEvent<HTMLDivElement>) => {
    const step = e.shiftKey ? 10 : 2;
    if (e.key === "ArrowLeft") setSplit((s) => Math.max(0, s - step));
    else if (e.key === "ArrowRight") setSplit((s) => Math.min(100, s + step));
    else if (e.key === "Home") setSplit(0);
    else if (e.key === "End") setSplit(100);
    else return;
    e.preventDefault();
  };

  const stageFile = (file: File | undefined) => {
    if (!file) return;
    setStage({ kind: "staged", file });
    noteInput.current?.focus();
  };

  const onDrop = (e: DragEvent<HTMLDivElement>) => {
    e.preventDefault();
    setDragging(false);
    stageFile(e.dataTransfer.files[0]);
  };

  const upload = async (file: File) => {
    setStage({ kind: "uploading", percent: 0 });
    try {
      const res = await fetch(`/v1/assets/${asset.id}/revisions`, {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({
          note: note.trim() || undefined,
          notifyClient: notify,
          resolvesCommentIds: openClientComments(latest, comments),
          upload: {
            filename: file.name,
            size: file.size,
            contentType: file.type || "application/octet-stream",
          },
        }),
      });
      if (!res.ok)
        throw new Error(
          ((await res.json().catch(() => ({}))) as { title?: string }).title ??
            `HTTP ${res.status}`,
        );
      const made = (await res.json()) as { revision: Revision; upload: Upload };
      const all = parts(file.size, made.upload.partSize);
      let sent = 0;
      for (const p of all) {
        const put = await fetch(`/v1/uploads/${made.upload.id}/parts/${p.number}`, {
          method: "PUT",
          headers: { "content-type": "application/octet-stream" },
          body: file.slice(p.start, p.end),
        });
        if (!put.ok) throw new Error(`HTTP ${put.status}`);
        sent += p.end - p.start;
        setStage({ kind: "uploading", percent: Math.round((sent / Math.max(1, file.size)) * 100) });
      }
      const done = await fetch(`/v1/uploads/${made.upload.id}/complete`, { method: "POST" });
      if (!done.ok) throw new Error(`HTTP ${done.status}`);
      setNote("");
      setStage({ kind: "waiting", number: made.revision.number });
      router.refresh();
    } catch (e) {
      setStage({ kind: "failed", reason: e instanceof Error ? e.message : String(e) });
    }
  };

  const groups = [...sorted].reverse().filter((r) => r.state === "ready");

  return (
    <div className={styles.page}>
      <header className={styles.bar}>
        <Link href={`/shoots/${shoot.id}`} className={styles.back}>
          ‹ {shoot.name}
        </Link>
        <h1 className={styles.title}>{asset.filename}</h1>
        {latest ? (
          <span className={styles.latest}>{t("versions.latest", { number: latest.number })}</span>
        ) : null}
        <span className={styles.spacer} />
        {right ? (
          <a
            className={styles.download}
            href={`/v1/assets/${asset.id}/download?revision=${right.number}`}
          >
            {t("versions.download")}
          </a>
        ) : null}
        <button
          type="button"
          className={styles.uploadButton}
          onClick={() => fileInput.current?.click()}
        >
          {t("versions.uploadNew")}
        </button>
      </header>

      <div className={styles.body}>
        <main className={styles.main}>
          <div className={styles.toolbar}>
            <div className={styles.modes} role="radiogroup" aria-label={t("versions.mode")}>
              {(["slider", "side", "single"] as const).map((m) => (
                <button
                  key={m}
                  type="button"
                  role="radio"
                  aria-checked={mode === m}
                  className={`${styles.mode} ${mode === m ? styles.modeOn : ""}`}
                  onClick={() => setMode(m)}
                >
                  {t(
                    m === "slider"
                      ? "versions.slider"
                      : m === "side"
                        ? "versions.sideBySide"
                        : "versions.single",
                  )}
                </button>
              ))}
            </div>
            <p className={styles.comparing}>
              {single
                ? t("versions.showing", { right: right ? versionName(t, right) : "" })
                : t("versions.comparing", {
                    left: versionName(t, left!),
                    right: versionName(t, right!),
                  })}
            </p>
          </div>

          <div className={styles.stage}>
            <div
              ref={box}
              className={`${styles.fit} ${mode === "side" && !single ? styles.side : ""} ${
                mode === "slider" && !single ? styles.scrub : ""
              }`}
              {...(mode === "slider" && !single ? scrub : {})}
              style={
                {
                  "--aspect": String(gradients ? 900 / 560 : aspectOf(right ?? asset)),
                } as CSSProperties
              }
            >
              {single ? (
                <div className={styles.layer}>{picture(right, styles.picture)}</div>
              ) : mode === "side" ? (
                <>
                  <div className={styles.half}>{picture(left, styles.picture)}</div>
                  <div className={styles.half}>{picture(right, styles.picture)}</div>
                </>
              ) : (
                <>
                  <div className={styles.layer}>{picture(left, styles.picture)}</div>
                  <div className={styles.layer} style={{ clipPath: `inset(0 0 0 ${split}%)` }}>
                    {picture(right, styles.picture)}
                  </div>
                  <div
                    className={styles.divider}
                    style={{ left: `${split}%` }}
                    aria-hidden="true"
                  />
                  <div
                    className={styles.handle}
                    ref={handle}
                    style={{ left: `clamp(22px, ${split}%, calc(100% - 22px))` }}
                    role="slider"
                    tabIndex={0}
                    aria-label={t("versions.divider")}
                    aria-valuemin={0}
                    aria-valuemax={100}
                    aria-valuenow={Math.round(split)}
                    onKeyDown={onSplitKey}
                  >
                    ‹ ›
                  </div>
                </>
              )}
              {mode !== "side" || single ? (
                <div
                  className={styles.layer}
                  style={single ? undefined : { clipPath: `inset(0 ${100 - split}% 0 0)` }}
                >
                  <Annotations
                    items={leftAnnotations}
                    aspect={aspectOf(asset)}
                    drawing={false}
                    color="#e5483b"
                    onDraw={() => {}}
                  />
                  {leftAnnotations.map((a, i) => {
                    const xs = a.shape.points.map((p) => p[0] ?? 0);
                    const ys = a.shape.points.map((p) => p[1] ?? 0);
                    return (
                      <span
                        key={a.id}
                        className={styles.pin}
                        style={{
                          left: `calc(${Math.min(...xs) * 100}% - 14px)`,
                          top: `calc(${Math.min(...ys) * 100}% - 14px)`,
                        }}
                        aria-label={t("versions.pin", { number: i + 1 })}
                      >
                        {i + 1}
                      </span>
                    );
                  })}
                </div>
              ) : null}
              {!single && left ? (
                <span className={`${styles.tag} ${styles.tagLeft}`}>{versionName(t, left)}</span>
              ) : null}
              {right ? (
                <span className={`${styles.tag} ${styles.tagRight}`}>{versionName(t, right)}</span>
              ) : null}
            </div>
          </div>

          <h2 className={styles.heading}>{t("versions.list")}</h2>
          <ol className={styles.cards}>
            {sorted.map((r) => {
              const count = comments.filter((c) => (c.revision ?? 1) === r.number).length;
              const isLatest = latest?.number === r.number;
              const status = statusOf(r, revisions, comments);
              const g = gradients?.[r.number];
              const ready = r.state === "ready";
              return (
                <li key={r.number}>
                  <button
                    type="button"
                    className={`${styles.card} ${r.number === right?.number ? styles.cardOn : ""}`}
                    aria-pressed={r.number === right?.number}
                    disabled={!ready}
                    onClick={() => setRightNumber(r.number)}
                  >
                    <span
                      className={styles.thumb}
                      style={g ? { background: `linear-gradient(${g[0]}, ${g[1]})` } : undefined}
                    >
                      {!g && ready ? (
                        // eslint-disable-next-line @next/next/no-img-element -- the address is a redirect to a signed link
                        <img
                          src={`/v1/assets/${asset.id}/renditions/thumb?revision=${r.number}`}
                          alt=""
                          loading="lazy"
                        />
                      ) : null}
                    </span>
                    <span className={styles.cardText}>
                      <span className={styles.cardTitle}>{versionName(t, r)}</span>
                      <span className={styles.cardLine}>{versionByline(t, r)}</span>
                      {!ready ? (
                        <span className={styles.cardLine}>
                          {r.state === "failed" ? t("versions.failed") : t("versions.processing")}
                        </span>
                      ) : isLatest && status ? (
                        <span
                          className={`${styles.cardLine} ${styles[`text_${status.kind}`] ?? ""}`}
                        >
                          {statusText(t, status)}
                        </span>
                      ) : (
                        <span className={styles.cardLine}>
                          {t.plural("versions.comments", count)}
                        </span>
                      )}
                    </span>
                  </button>
                </li>
              );
            })}
            <li>
              <button
                type="button"
                className={styles.addCard}
                aria-label={t("versions.addLabel", { number: nextNumber })}
                onClick={() => fileInput.current?.click()}
              >
                {t("versions.add", { number: nextNumber })}
              </button>
            </li>
          </ol>
        </main>

        <aside className={styles.panel}>
          <h2 className={styles.panelTitle}>{t("versions.title")}</h2>
          <div className={styles.history}>
            {groups.map((r) => {
              const status = statusOf(r, revisions, comments);
              // the history tells the client's requests; the team's replies are in the lightbox
              const own = comments.filter(
                (c) => (c.revision ?? 1) === r.number && c.authorIsClient,
              );
              const isLatest = latest?.number === r.number;
              return (
                <section key={r.number} className={styles.group} aria-label={versionName(t, r)}>
                  <div className={styles.groupHead}>
                    <span
                      className={`${styles.version} ${latest?.number === r.number ? styles.versionLatest : ""}`}
                    >
                      {versionName(t, r)}
                    </span>
                    {status ? (
                      <span className={`${styles.status} ${styles[`status_${status.kind}`] ?? ""}`}>
                        {statusText(t, status)}
                      </span>
                    ) : null}
                  </div>
                  {r.note ? <p className={styles.note}>{r.note}</p> : null}
                  {(isLatest ? addressesText(t, r, comments) : []).map((line) => (
                    <p key={line} className={styles.addresses}>
                      {line}
                    </p>
                  ))}
                  {own.map((c) => (
                    <article key={c.id} className={styles.comment}>
                      <p className={styles.commentHead}>
                        <span>{shortName(c.author)}</span>
                        <span className={styles.when}>{dayMonth(c.createdAt)}</span>
                      </p>
                      <p className={styles.commentBody}>{c.body}</p>
                    </article>
                  ))}
                </section>
              );
            })}
          </div>

          <h2 className={styles.heading}>{t("versions.new")}</h2>
          <div
            className={`${styles.drop} ${dragging ? styles.dropOver : ""}`}
            onDragOver={(e) => {
              e.preventDefault();
              setDragging(true);
            }}
            onDragLeave={() => setDragging(false)}
            onDrop={onDrop}
          >
            {stage.kind === "staged" ? (
              <>
                <p className={styles.dropTitle}>
                  {t("versions.staged", { name: stage.file.name })}
                </p>
                <button
                  type="button"
                  className={styles.dropButton}
                  onClick={() => upload(stage.file)}
                >
                  {t("versions.upload", { number: nextNumber })}
                </button>
              </>
            ) : stage.kind === "uploading" ? (
              <p className={styles.dropTitle} role="status">
                {t("versions.uploading", { percent: stage.percent })}
              </p>
            ) : stage.kind === "waiting" ? (
              <p className={styles.dropTitle} role="status">
                {t("versions.waiting", { number: stage.number })}
              </p>
            ) : (
              <>
                <button
                  type="button"
                  className={styles.dropTitle}
                  onClick={() => fileInput.current?.click()}
                >
                  {t("versions.drop")}
                </button>
                <p className={styles.dropHint}>
                  {stage.kind === "failed"
                    ? t("versions.uploadFailed", { reason: stage.reason })
                    : t("versions.dropHint", { number: nextNumber })}
                </p>
              </>
            )}
            <input
              ref={fileInput}
              type="file"
              className={styles.hidden}
              aria-label={t("versions.choose")}
              accept={asset.kind === "video" ? "video/*" : "image/*"}
              onChange={(e) => {
                stageFile(e.currentTarget.files?.[0]);
                e.currentTarget.value = "";
              }}
            />
          </div>
          <input
            ref={noteInput}
            className={styles.noteInput}
            placeholder={t("versions.note")}
            aria-label={t("versions.note")}
            maxLength={1000}
            value={note}
            onChange={(e) => setNote(e.currentTarget.value)}
          />
          <label className={styles.toggleRow}>
            <span>{t("versions.notify")}</span>
            <input
              type="checkbox"
              role="switch"
              className={styles.toggle}
              checked={notify}
              onChange={(e) => setNotify(e.currentTarget.checked)}
            />
          </label>
          <label className={styles.toggleRow}>
            <span>{t("versions.earlier")}</span>
            <input
              type="checkbox"
              role="switch"
              className={styles.toggle}
              checked={earlier}
              onChange={(e) => changeEarlier(e.currentTarget.checked)}
            />
          </label>
          {settingError ? (
            <p className={styles.settingError} role="alert">
              {settingError}
            </p>
          ) : null}
        </aside>
      </div>
    </div>
  );
}

function statusText(t: ReturnType<typeof useT>, s: VersionStatus): string {
  switch (s.kind) {
    case "approved":
      return t("versions.status.approved");
    case "awaiting":
      return t("versions.status.awaiting");
    case "changes":
      return t("versions.status.changes");
    case "resolved":
      return t("versions.status.resolved", { number: s.number });
  }
}
