// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import { revisionQuery } from "@/lib/media";
import type {
  Annotation,
  Asset,
  AssetPicks,
  ColorLabel,
  Comment,
  Flag,
  ReviewTools,
  Revision,
  Shape,
  Theme,
} from "@/api/types";
import { useT } from "@/i18n/provider";
import { toggled, trayLabels } from "@/lib/clientGallery";
import { formatDuration } from "@/lib/gallery";
import { aspectOf, relativeTime, shortName } from "@/lib/lightbox";
import { latestReady } from "@/lib/versions";
import { commentTimecode, FRAME_MS, onShow, type Range } from "@/lib/video";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useId, useRef, useState, type CSSProperties, type FormEvent } from "react";
import { RemoveFiles } from "@/components/gallery/RemoveFiles";
import { Annotations } from "./Annotations";
import { ClientFeedback } from "./ClientFeedback";
import { FileInfo } from "./FileInfo";
import { VersionBar } from "./VersionBar";
import { VideoStage } from "./VideoStage";
import styles from "./Lightbox.module.css";

export type LightboxTheme = Theme;

type Marks = { stars: number; labels: ColorLabel[]; flag: Flag | null; liked: boolean };

const penColors = [
  { name: "red", value: "#e5483b" },
  { name: "yellow", value: "#ffd84d" },
  { name: "white", value: "#ffffff" },
] as const;

// the extra look of a chosen flag when the gallery has "Colored flags" on; Yes is the green of every chosen flag
const flagColor = { yes: "", maybe: styles.flagMaybe, no: styles.flagNo } as const;

const HIDE_KEY = "sb.lightbox.scribblesHidden";

const flagKeys = {
  yes: "lightbox.flagYes",
  maybe: "lightbox.flagMaybe",
  no: "lightbox.flagNo",
} as const;
const labelKeys: Record<string, ColorLabel> = {
  r: "red",
  y: "yellow",
  g: "green",
  b: "blue",
  p: "purple",
};

/** The marks this person edits: the team's for the photographer, their own for a guest. */
function marksOf(asset: Asset, mode: "staff" | "guest"): Marks {
  const r = mode === "staff" ? asset.review?.mine : asset.review;
  return {
    stars: Math.round(r?.stars ?? 0),
    labels: r?.labels ?? [],
    flag: r?.flag ?? null,
    liked: mode === "staff" ? Boolean(asset.review?.mine?.liked) : (asset.review?.likes ?? 0) > 0,
  };
}

/** Comments in the order of the clip: those on the timeline by time, then the others as they came. */
function onTimeline(list: Comment[]): Comment[] {
  const timed = list
    .filter((c) => c.timecode)
    .sort((a, b) => a.timecode!.startMs - b.timecode!.startMs);
  return [...timed, ...list.filter((c) => !c.timecode)];
}

/** How far a finger moves on the photo to go to the next or the previous one. */
const SWIPE_PX = 60;

/** Set before going from the last file to the first, read by the lightbox that opens. */
const WRAPPED_KEY = "shootbox.lightbox.wrapped";
const TOAST_MS = 3500;

export type StripItem = { asset: Asset; href: string };

/**
 * One file, large (screens 08 and 14): the picture with its drawings and the pen, the files around it, and the
 * feedback panel with marks and comments. Keys: arrows go through the files, Escape closes, 0–5, H and the label
 * letters mark the file.
 */
export function Lightbox({
  mode,
  api,
  theme = "dark",
  asset,
  comments: initialComments,
  annotations: initialAnnotations,
  index,
  total,
  strip,
  previousHref,
  nextHref,
  nextWraps = false,
  closeHref,
  tools,
  canDownload,
  versionsHref,
  gradients,
  initialPen = false,
  initialHideScribbles = false,
  initialVideo,
  canvasBrightness = 50,
  showColorProfile = true,
  revisions,
  clientFeedback,
  canEdit = false,
  initialTab = "feedback",
  infoPreset,
}: {
  mode: "staff" | "guest";
  /** "/v1" for the photographer, "/g/v1" on a share link. */
  api: string;
  theme?: LightboxTheme;
  asset: Asset;
  comments: Comment[];
  annotations: Annotation[];
  index: number;
  total: number;
  strip: StripItem[];
  previousHref?: string;
  nextHref?: string;
  /** "Next" starts again from the first file: the one after the last. */
  nextWraps?: boolean;
  closeHref: string;
  tools: ReviewTools;
  canDownload: boolean;
  /** The photographer's way to the versions of the file (screen 13). */
  versionsHref?: string;
  /** Fixed pictures for design checks, by asset id. */
  gradients?: Record<string, [string, string]>;
  /** Start with the pen on, for design checks. */
  initialPen?: boolean;
  /** Start with the scribbles left off the picture, for design checks (screen 32). */
  initialHideScribbles?: boolean;
  /** Where a clip stands, for design checks: the time, the selected section, and whether it plays. */
  initialVideo?: { timeMs: number; selection: Range | null; playing: boolean };
  /** How bright the neutral canvas of the proofing theme starts, until the person moves the slider. */
  canvasBrightness?: number;
  /** Show the ICC profile of the file in the proofing theme. */
  showColorProfile?: boolean;
  /** The versions a client may see, newest first. Given, a client gets the version bar of screen 26. */
  revisions?: Revision[];
  /** What the clients chose on this file, for the photographer (screen 29). */
  clientFeedback?: AssetPicks;
  /** The person may rename and remove the file and edit its caption and tags: the panel gets an Info tab. */
  canEdit?: boolean;
  /** The tab of the panel at first, for design checks (screen 36). */
  initialTab?: "feedback" | "info";
  /** For design checks: a new name being typed in the Info tab. */
  infoPreset?: { stem: string };
}) {
  const t = useT();
  const router = useRouter();
  const keysId = useId();
  const [marks, setMarks] = useState<Marks>(() => marksOf(asset, mode));
  const [likes, setLikes] = useState(asset.review?.likes ?? 0);
  const [comments, setComments] = useState(initialComments);
  const [annotations, setAnnotations] = useState(initialAnnotations);
  const [pen, setPen] = useState(initialPen);
  /** On a phone the comments are a sheet over the photo, opened by "Comment". */
  const [sheet, setSheet] = useState(false);
  const swipe = useRef<number | null>(null);
  const [wrapped, setWrapped] = useState(false);

  /** To the next file; from the last one that is the first, and the page that opens says so. */
  const goNext = () => {
    if (!nextHref) return;
    if (nextWraps) sessionStorage.setItem(WRAPPED_KEY, "1");
    router.push(nextHref);
  };

  // arrived from the last file: say that this is the start again, for a moment
  useEffect(() => {
    if (sessionStorage.getItem(WRAPPED_KEY) === null) return;
    sessionStorage.removeItem(WRAPPED_KEY);
    // eslint-disable-next-line react-hooks/set-state-in-effect -- the flag is only readable in the browser
    setWrapped(true);
    const gone = setTimeout(() => setWrapped(false), TOAST_MS);
    return () => clearTimeout(gone);
  }, [asset.id]);
  const [penColor, setPenColor] = useState<string>(penColors[0].value);
  const [error, setError] = useState<string | null>(null);
  const [brightness, setBrightness] = useState(canvasBrightness);
  const root = useRef<HTMLDivElement>(null);
  const videoRef = useRef<HTMLVideoElement>(null);
  /** Scribbles are only left off the picture: they stay in `annotations` and on the server. Lasts for the visit. */
  const [hideScribbles, setHidden] = useState(false);
  /** Whether the browser can show an element full screen, and whether the lightbox is. */
  const [canFull, setCanFull] = useState(false);
  const [full, setFull] = useState(false);
  const [hint, setHint] = useState(false);
  /** When the browser itself ended full screen (its own Escape), so that the same Escape does not close the lightbox. */
  const leftFullAt = useRef(0);
  /** True while the lightbox asked to leave full screen, so that this does not count as the browser's Escape. */
  const exiting = useRef(false);
  /** The lightbox is made anew for every file, so "hidden" is kept for the visit in the session, until it is closed. */
  const setHideScribbles = (hide: boolean | ((was: boolean) => boolean)) => {
    const next = typeof hide === "function" ? hide(hideScribbles) : hide;
    setHidden(next);
    if (next) sessionStorage.setItem(HIDE_KEY, "1");
    else sessionStorage.removeItem(HIDE_KEY);
  };
  const leave = () => sessionStorage.removeItem(HIDE_KEY);
  const [timeMs, setTimeMs] = useState(initialVideo?.timeMs ?? 0);
  const [selection, setSelection] = useState<Range | null>(initialVideo?.selection ?? null);
  const [viewed, setViewed] = useState<number | null>(null);
  const isVideo = asset.kind === "video";
  const proof = theme === "light-gray";
  const [tab, setTab] = useState<"feedback" | "info">(canEdit ? initialTab : "feedback");
  /** The file as last saved in the Info tab, until the page the server sends has it too. */
  const [saved, setSaved] = useState<Asset | null>(null);
  const current = saved && saved.id === asset.id ? saved : asset;
  const [removing, setRemoving] = useState(false);

  // another file: start from what the server sent for it
  useEffect(() => {
    /* eslint-disable react-hooks/set-state-in-effect -- follows the file the server sent */
    setMarks(marksOf(asset, mode));
    setLikes(asset.review?.likes ?? 0);
    setComments(initialComments);
    setAnnotations(initialAnnotations);
    setError(null);
    setViewed(null);
    if (!initialVideo) {
      setTimeMs(0);
      setSelection(null);
    }
    /* eslint-enable react-hooks/set-state-in-effect */
  }, [asset, mode, initialComments, initialAnnotations, initialVideo, revisions]);

  useEffect(() => {
    const raw = localStorage.getItem("sb.proof.brightness");
    const saved = raw === null ? NaN : Number(raw);
    if (!(saved >= 0 && saved <= 100)) return;
    // eslint-disable-next-line react-hooks/set-state-in-effect -- the saved choice is only readable in the browser
    setBrightness(saved);
  }, []);

  useEffect(() => {
    // iPhone Safari has no full screen for pictures; there the button is left out
    // eslint-disable-next-line react-hooks/set-state-in-effect -- only the browser knows
    setCanFull(document.fullscreenEnabled === true);
    // the whole page is the full screen element, so it stays while the next file is shown
    const on = () => document.fullscreenElement === document.documentElement;
    setFull(on());
    setHidden(initialHideScribbles || sessionStorage.getItem(HIDE_KEY) === "1");
    const onChange = () => {
      const now = on();
      if (!now && !exiting.current) leftFullAt.current = Date.now();
      exiting.current = false;
      setFull(now);
      setHint(now);
    };
    document.addEventListener("fullscreenchange", onChange);
    return () => document.removeEventListener("fullscreenchange", onChange);
  }, [initialHideScribbles]);

  useEffect(() => {
    if (!hint) return;
    const timer = window.setTimeout(() => setHint(false), 4000);
    return () => window.clearTimeout(timer);
  }, [hint]);

  const exitFullscreen = () => {
    exiting.current = true;
    void document.exitFullscreen().catch(() => {
      exiting.current = false;
    });
  };

  const toggleFullscreen = () => {
    if (document.fullscreenElement) exitFullscreen();
    else void document.documentElement.requestFullscreen().catch(() => undefined);
  };

  /** The version on show: drawings belong to one version and only those of it are shown. */
  const shownRevision =
    viewed ??
    (revisions ? latestReady(revisions)?.number : undefined) ??
    asset.currentRevision ??
    1;
  const shown = annotations.filter((a) => (a.revision ?? 1) === shownRevision);
  /** The caller's own drawings on this version, oldest first: "Undo" takes back the newest, also from an earlier visit. */
  const mine = shown.filter((a) => a.mine);

  const put = (path: string, body: object) =>
    fetch(`${api}/assets/${asset.id}/${path}`, {
      method: "PUT",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(body),
    }).then((r) => r.ok);

  const change = async (patch: Partial<Marks>) => {
    const before = marks;
    const beforeLikes = likes;
    setMarks({ ...marks, ...patch });
    if (patch.liked !== undefined && patch.liked !== marks.liked)
      setLikes(likes + (patch.liked ? 1 : -1));
    setError(null);
    let ok = true;
    try {
      if (patch.stars !== undefined) ok = (await put("rating", { stars: patch.stars })) && ok;
      if (patch.labels !== undefined) ok = (await put("labels", { labels: patch.labels })) && ok;
      if (patch.flag !== undefined) ok = (await put("flag", { flag: patch.flag })) && ok;
      if (patch.liked !== undefined) ok = (await put("like", { liked: patch.liked })) && ok;
    } catch {
      ok = false;
    }
    if (!ok) {
      setMarks(before);
      setLikes(beforeLikes);
      setError(t("client.markFailed"));
    }
  };

  const draw = async (shape: Shape) => {
    const res = await fetch(`${api}/assets/${asset.id}/annotations`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      // a drawing belongs to the version it is made on, which may be an earlier one
      body: JSON.stringify({ shape, revision: shownRevision }),
    }).catch(() => null);
    if (!res?.ok) {
      setError(t("lightbox.drawFailed"));
      return;
    }
    const made = (await res.json()) as Annotation;
    setAnnotations((a) => [...a, { ...made, mine: true }]);
  };

  const undo = async () => {
    const last = mine[mine.length - 1];
    if (!last) return;
    const res = await fetch(`${api}/annotations/${last.id}`, { method: "DELETE" }).catch(
      () => null,
    );
    if (res?.ok) setAnnotations((a) => a.filter((x) => x.id !== last.id));
    else setError(t("lightbox.undoFailed"));
  };

  const send = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const form = e.currentTarget;
    const body = String(new FormData(form).get("body") ?? "").trim();
    if (!body) return;
    const timecode = isVideo
      ? commentTimecode(selection, timeMs, asset.durationMs ?? 0)
      : undefined;
    const res = await fetch(`${api}/assets/${asset.id}/comments`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(timecode ? { body, timecode } : { body }),
    }).catch(() => null);
    if (!res?.ok) {
      setError(t("lightbox.commentFailed"));
      return;
    }
    const made = (await res.json()) as Comment;
    setComments((c) => [...c, made]);
    setSelection(null);
    form.reset();
  };

  const seek = (ms: number) => {
    const at = Math.max(0, Math.min(ms, asset.durationMs ?? 0));
    if (videoRef.current) videoRef.current.currentTime = at / 1000;
    setTimeMs(at);
  };

  const canDraw = tools.annotations !== false && !proof;

  // keys work anywhere in the lightbox, except while typing
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const target = e.target as HTMLElement | null;
      if (
        target &&
        (target.tagName === "INPUT" ||
          target.tagName === "TEXTAREA" ||
          target.isContentEditable ||
          // the track keeps its own arrow keys
          (target.getAttribute?.("role") === "slider" && e.key.startsWith("Arrow")))
      )
        return;
      if (e.altKey || e.ctrlKey || e.metaKey) return;
      const clip = videoRef.current;
      if (isVideo && e.key === " " && clip) {
        if (clip.paused) void clip.play().catch(() => undefined);
        else clip.pause();
      } else if (isVideo && (e.key === "," || e.key === ".")) {
        clip?.pause();
        seek(timeMs + (e.key === "." ? FRAME_MS : -FRAME_MS));
      } else if (isVideo && (e.key === "c" || e.key === "C") && tools.comments !== false) {
        clip?.pause();
        root.current?.querySelector<HTMLInputElement>("input[name=body]")?.focus();
      } else if (e.key === "ArrowLeft" && previousHref) router.push(previousHref);
      else if (e.key === "ArrowRight" && nextHref) goNext();
      else if (e.key === "Escape") {
        // in full screen Escape only leaves it; the browser may also tell us a moment after it did
        if (document.fullscreenElement) exitFullscreen();
        else if (full || Date.now() - leftFullAt.current < 400) return;
        else {
          leave();
          router.push(closeHref);
        }
      } else if ((e.key === "f" || e.key === "F") && canFull && !isVideo) toggleFullscreen();
      else if ((e.key === "s" || e.key === "S") && canDraw && !isVideo) setHideScribbles((h) => !h);
      else if (full)
        return; // nothing is marked on a picture whose marks are not on the screen
      else if (/^[0-5]$/.test(e.key) && tools.stars !== false) change({ stars: Number(e.key) });
      else if ((e.key === "h" || e.key === "H") && tools.likes !== false)
        change({ liked: !marks.liked });
      else if (labelKeys[e.key.toLowerCase()] && tools.colorLabels !== false) {
        const l = labelKeys[e.key.toLowerCase()]!;
        change({ labels: toggled(marks.labels, l) });
      } else return;
      e.preventDefault();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  });

  const timePlaceholder = () =>
    selection?.endMs !== undefined
      ? t("video.commentRange", {
          from: formatDuration(selection.startMs),
          to: formatDuration(selection.endMs),
        })
      : t("video.commentAt", { time: formatDuration(selection?.startMs ?? timeMs) });
  const aspect = aspectOf(asset);
  const gradient = gradients?.[asset.id];
  const media = (kind: string) =>
    `${api}/assets/${asset.id}/renditions/${kind}${viewed ? `?revision=${viewed}` : revisionQuery(asset)}`;
  const versionBar = !isVideo && revisions && revisions.length > 0;

  return (
    <div
      ref={root}
      className={`${styles.box} ${proof ? styles.proof : ""} ${isVideo ? styles.videoBox : proof ? "" : styles.photoBox} ${full ? styles.full : ""}`}
      data-theme={theme}
      style={
        proof ? ({ "--canvas": `hsl(0 0% ${30 + brightness * 0.5}%)` } as CSSProperties) : undefined
      }
      aria-describedby={keysId}
    >
      <p id={keysId} className={styles.hidden}>
        {t("lightbox.keys")}
      </p>
      <header className={styles.head}>
        <Link href={closeHref} className={styles.close} onClick={leave}>
          {t("lightbox.close")}
        </Link>
        <h1 className={styles.title}>
          <span className={styles.filename}>{current.filename}</span>
          <span className={styles.position}>
            {t(isVideo ? "video.position" : "lightbox.position", { index: index + 1, total })}
          </span>
        </h1>
        <span className={styles.actions}>
          {versionsHref ? (
            <Link href={versionsHref} className={styles.download}>
              {t("versions.open")}
            </Link>
          ) : null}
          {canDownload ? (
            <a href={`${api}/assets/${asset.id}/download`} className={styles.download}>
              {t("lightbox.download")}
            </a>
          ) : null}
        </span>
      </header>

      {isVideo ? (
        <div className={styles.videoColumn}>
          <VideoStage
            asset={asset}
            src={media("video-720p")}
            poster={media("poster")}
            gradient={gradient}
            videoRef={videoRef}
            comments={comments}
            annotations={shown}
            timeMs={timeMs}
            onTime={setTimeMs}
            selection={selection}
            onSelect={setSelection}
            initialPlaying={initialVideo?.playing}
          />
        </div>
      ) : (
        <div
          className={styles.stage}
          onTouchStart={(e) => {
            swipe.current = pen || e.touches.length !== 1 ? null : (e.touches[0]?.clientX ?? null);
          }}
          onTouchEnd={(e) => {
            const start = swipe.current;
            swipe.current = null;
            const end = e.changedTouches[0]?.clientX;
            if (start === null || end === undefined || Math.abs(end - start) < SWIPE_PX) return;
            if (end < start) goNext();
            else if (previousHref) router.push(previousHref);
          }}
        >
          <div className={styles.fit} style={{ "--aspect": String(aspect) } as CSSProperties}>
            {gradient ? (
              <div
                className={styles.picture}
                style={{ background: `linear-gradient(${gradient[0]}, ${gradient[1]})` }}
              />
            ) : (
              // eslint-disable-next-line @next/next/no-img-element -- the address is a redirect to a signed link
              <img
                className={styles.picture}
                src={media("preview")}
                alt={t("lightbox.photo", { name: asset.filename })}
              />
            )}
            <Annotations
              items={hideScribbles ? [] : shown}
              aspect={aspect}
              drawing={pen}
              color={penColor}
              onDraw={draw}
            />
            {canDraw || canFull ? (
              <div className={styles.tools}>
                {canDraw ? (
                  <>
                    <button
                      type="button"
                      className={`${styles.tool} ${pen ? styles.toolOn : ""}`}
                      aria-pressed={pen}
                      onClick={() => {
                        if (!pen) setHideScribbles(false); // drawing on a picture without its scribbles would confuse
                        setPen(!pen);
                      }}
                    >
                      {t("lightbox.pen")}
                    </button>
                    <button
                      type="button"
                      className={styles.tool}
                      onClick={undo}
                      disabled={mine.length === 0 || hideScribbles}
                    >
                      {t("lightbox.undo")}
                    </button>
                    {penColors.map((c) => (
                      <button
                        key={c.name}
                        type="button"
                        className={`${styles.penColor} ${penColor === c.value ? styles.penOn : ""}`}
                        style={{ background: c.value }}
                        aria-label={t("lightbox.penColor", { color: t(`color.${c.name}`) })}
                        aria-pressed={penColor === c.value}
                        onClick={() => {
                          setPenColor(c.value);
                          setHideScribbles(false);
                          setPen(true);
                        }}
                      />
                    ))}
                    <button
                      type="button"
                      className={`${styles.tool} ${hideScribbles ? styles.toolOn : ""}`}
                      aria-pressed={hideScribbles}
                      aria-keyshortcuts="S"
                      onClick={() => setHideScribbles(!hideScribbles)}
                    >
                      {t(hideScribbles ? "lightbox.showScribbles" : "lightbox.hideScribbles")}
                    </button>
                  </>
                ) : null}
                {/* in the proofing theme the button sits in the brightness row instead (screen 14) */}
                {canFull && !proof ? (
                  <button
                    type="button"
                    className={`${styles.tool} ${styles.fullscreen}`}
                    aria-keyshortcuts="F"
                    onClick={toggleFullscreen}
                  >
                    {t("lightbox.fullscreen")}
                  </button>
                ) : null}
              </div>
            ) : null}
          </div>
        </div>
      )}

      {proof ? (
        <div className={styles.proofBar}>
          <label className={styles.brightness}>
            <span>{t("lightbox.brightness")}</span>
            <input
              type="range"
              min={0}
              max={100}
              value={brightness}
              onChange={(e) => {
                const v = Number(e.currentTarget.value);
                setBrightness(v);
                localStorage.setItem("sb.proof.brightness", String(v));
              }}
            />
          </label>
          <span className={styles.proofNote}>{t("lightbox.proofTheme")}</span>
          {canFull ? (
            <button
              type="button"
              className={`${styles.tool} ${styles.fullscreenProof}`}
              aria-keyshortcuts="F"
              onClick={toggleFullscreen}
            >
              {t("lightbox.fullscreen")}
            </button>
          ) : null}
          {showColorProfile ? (
            <span className={styles.icc}>
              {asset.colorProfile
                ? t("lightbox.icc", { profile: asset.colorProfile })
                : t("lightbox.iccUnknown")}
            </span>
          ) : null}
        </div>
      ) : null}

      <nav
        className={`${styles.strip} ${versionBar ? styles.hasVersions : ""}`}
        aria-label={t("lightbox.strip")}
      >
        {versionBar ? (
          <VersionBar
            api={api}
            assetId={asset.id}
            revisions={revisions}
            viewed={viewed}
            onView={setViewed}
            canApprove={tools.approvals !== false}
          />
        ) : null}
        {isVideo ? <h2 className={styles.stripTitle}>{t("video.clips")}</h2> : null}
        <div className={styles.thumbs}>
          {strip.map((s) => {
            const g = gradients?.[s.asset.id];
            const current = s.asset.id === asset.id;
            return (
              <Link
                key={s.asset.id}
                href={s.href}
                className={`${styles.thumb} ${current ? styles.current : ""}`}
                aria-current={current ? "true" : undefined}
                aria-label={s.asset.filename}
                style={g ? { background: `linear-gradient(${g[0]}, ${g[1]})` } : undefined}
              >
                {!g ? (
                  // eslint-disable-next-line @next/next/no-img-element -- the address is a redirect to a signed link
                  <img src={`${api}/assets/${s.asset.id}/renditions/thumb`} alt="" loading="lazy" />
                ) : null}
                {isVideo ? (
                  <span className={styles.length}>▶ {formatDuration(s.asset.durationMs ?? 0)}</span>
                ) : null}
              </Link>
            );
          })}
        </div>
        {previousHref ? (
          <Link href={previousHref} className={styles.hidden}>
            {t("lightbox.previous")}
          </Link>
        ) : null}
        {nextHref ? (
          <Link
            href={nextHref}
            className={styles.hidden}
            onClick={() => nextWraps && sessionStorage.setItem(WRAPPED_KEY, "1")}
          >
            {t("lightbox.next")}
          </Link>
        ) : null}
      </nav>

      <aside className={`${styles.panel} ${clientFeedback ? styles.panelTall : ""}`}>
        {canEdit ? (
          <div className={styles.tabs} role="tablist" aria-label={t("info.tabs")}>
            {(["feedback", "info"] as const).map((name) => (
              <button
                key={name}
                type="button"
                role="tab"
                aria-selected={tab === name}
                className={`${styles.tab} ${tab === name ? styles.tabOn : ""}`}
                onClick={() => setTab(name)}
              >
                {t(name === "info" ? "info.tab" : "lightbox.feedback")}
              </button>
            ))}
          </div>
        ) : (
          <h2 className={styles.panelTitle}>{t("lightbox.feedback")}</h2>
        )}
        {/* those who cannot open the Info tab, clients above all, read the caption here */}
        {!canEdit && current.caption ? <p className={styles.caption}>{current.caption}</p> : null}
        {tab === "info" ? (
          <FileInfo
            asset={current}
            api={api}
            preset={infoPreset}
            onSaved={(a) => {
              setSaved(a);
              router.refresh();
            }}
            onRemove={() => setRemoving(true)}
          />
        ) : (
          <>
            {tools.stars !== false ? (
              <section>
                <h3 className={styles.section}>{t("lightbox.rating")}</h3>
                <div className={styles.ratingRow}>
                  <span className={styles.stars} role="group" aria-label={t("lightbox.rating")}>
                    {[1, 2, 3, 4, 5].map((n) => (
                      <button
                        key={n}
                        type="button"
                        className={styles.star}
                        aria-label={
                          n === marks.stars ? t("client.rateClear") : t("client.rate", { count: n })
                        }
                        aria-pressed={n <= marks.stars}
                        onClick={() => change({ stars: n === marks.stars ? 0 : n })}
                      >
                        {n <= marks.stars ? "★" : "☆"}
                      </button>
                    ))}
                  </span>
                  {proof ? <span className={styles.hint}>{t("lightbox.pressKeys")}</span> : null}
                </div>
              </section>
            ) : null}
            {tools.colorLabels !== false ? (
              <section>
                <h3 className={`${styles.section} ${styles.strong}`}>{t("lightbox.colorLabel")}</h3>
                <div className={styles.labels}>
                  {trayLabels.map((l) => (
                    <button
                      key={l}
                      type="button"
                      className={`${styles.label} ${marks.labels.includes(l) ? styles.labelOn : ""}`}
                      style={{ background: `var(--label-${l})` }}
                      aria-label={t("client.label", { label: t(`label.${l}`) })}
                      aria-pressed={marks.labels.includes(l)}
                      onClick={() => change({ labels: toggled(marks.labels, l) })}
                    >
                      {marks.labels.includes(l) ? (
                        <span className={styles.labelCheck} aria-hidden="true">
                          ✓
                        </span>
                      ) : null}
                    </button>
                  ))}
                </div>
                <p className={styles.labelHint}>
                  {marks.labels.length > 0
                    ? t("lightbox.colorLabelHint", {
                        names: marks.labels
                          .map((l) => t(`label.${l}`).replace(/^./u, (c) => c.toLocaleUpperCase()))
                          .join(" + "),
                      })
                    : t("lightbox.colorLabelNone")}
                </p>
              </section>
            ) : null}
            {tools.flags !== false || tools.likes !== false ? (
              <section>
                {!isVideo ? <h3 className={styles.section}>{t("lightbox.flag")}</h3> : null}
                <div className={styles.flags}>
                  {tools.flags !== false
                    ? (["yes", "maybe", "no"] as const).map((f) => (
                        <button
                          key={f}
                          type="button"
                          className={`${styles.flag} ${marks.flag === f ? styles.flagOn : ""} ${
                            marks.flag === f && tools.coloredFlags !== false ? flagColor[f] : ""
                          }`}
                          aria-pressed={marks.flag === f}
                          onClick={() => change({ flag: marks.flag === f ? null : f })}
                        >
                          {t(flagKeys[f])}
                        </button>
                      ))
                    : null}
                  {tools.likes !== false ? (
                    <button
                      type="button"
                      className={`${styles.flag} ${styles.heart} ${marks.liked ? styles.heartOn : ""}`}
                      aria-pressed={marks.liked}
                      onClick={() => change({ liked: !marks.liked })}
                    >
                      {mode === "staff"
                        ? marks.liked
                          ? t("lightbox.liked", { count: likes })
                          : t("lightbox.likeCount", { count: likes })
                        : marks.liked
                          ? t("lightbox.likedMine")
                          : t("lightbox.like")}
                    </button>
                  ) : null}
                </div>
              </section>
            ) : null}
            {mode === "staff" && clientFeedback ? <ClientFeedback picks={clientFeedback} /> : null}
            {tools.comments !== false ? (
              <section className={`${styles.commentsSection} ${sheet ? styles.sheetOpen : ""}`}>
                <button type="button" className={styles.sheetClose} onClick={() => setSheet(false)}>
                  {t("lightbox.commentsClose")}
                </button>
                <h3 className={`${styles.section} ${styles.strong}`}>
                  {t(isVideo ? "video.comments" : "lightbox.comments")}
                </h3>
                <ol className={styles.comments}>
                  {comments.length === 0 ? (
                    <li className={styles.noComments}>{t("lightbox.noComments")}</li>
                  ) : null}
                  {(isVideo ? onTimeline(comments) : comments).map((c) => (
                    <li
                      key={c.id}
                      className={`${styles.comment} ${c.authorIsClient === false ? styles.team : ""} ${c.resolved ? styles.resolved : ""}`}
                    >
                      <p className={styles.commentHead}>
                        {isVideo && c.timecode ? (
                          <button
                            type="button"
                            className={`${styles.chip} ${onShow(c.timecode, timeMs) ? styles.chipNow : ""}`}
                            aria-label={t("video.jump", {
                              time: formatDuration(c.timecode.startMs),
                            })}
                            onClick={() => {
                              seek(c.timecode!.startMs);
                              setSelection(
                                c.timecode!.endMs !== undefined ? { ...c.timecode! } : null,
                              );
                            }}
                          >
                            {formatDuration(c.timecode.startMs)}
                          </button>
                        ) : null}
                        <span>{shortName(c.author)}</span>
                        <span className={styles.when}>{relativeTime(t, c.createdAt)}</span>
                        {c.resolved ? (
                          <span className={styles.when}>{t("lightbox.resolved")}</span>
                        ) : null}
                      </p>
                      <p className={styles.commentBody}>{c.body}</p>
                    </li>
                  ))}
                </ol>
                <form className={styles.compose} onSubmit={send}>
                  {!proof ? (
                    <button type="submit" className={styles.send}>
                      {t("lightbox.send")}
                    </button>
                  ) : null}
                  <input
                    name="body"
                    className={styles.input}
                    placeholder={isVideo ? timePlaceholder() : t("lightbox.addComment")}
                    aria-label={t("lightbox.addComment")}
                    maxLength={4000}
                    autoComplete="off"
                  />
                </form>
              </section>
            ) : null}
          </>
        )}
        <div className={styles.mobileActions}>
          {tools.comments !== false ? (
            <button
              type="button"
              className={styles.mobileButton}
              aria-expanded={sheet}
              onClick={() => setSheet(!sheet)}
            >
              {t("lightbox.commentButton")}
            </button>
          ) : null}
          {canDraw && !isVideo ? (
            <button
              type="button"
              className={`${styles.mobileButton} ${pen ? styles.mobileOn : ""}`}
              aria-pressed={pen}
              onClick={() => setPen(!pen)}
            >
              {t("lightbox.draw")}
            </button>
          ) : null}
        </div>
        <p className={styles.error} role="status">
          {error}
        </p>
      </aside>
      {removing ? (
        <RemoveFiles
          api={api}
          files={[{ id: asset.id, filename: current.filename }]}
          onClose={() => setRemoving(false)}
          onRemoved={(_, all) => {
            if (!all) return;
            // the file is gone: on to the next one, or back to the gallery
            leave();
            router.replace((nextWraps ? undefined : nextHref) ?? previousHref ?? closeHref);
            router.refresh();
          }}
        />
      ) : null}
      {wrapped ? (
        <p className={styles.toast} role="status">
          {t("lightbox.wrapped")}
        </p>
      ) : null}
      {full && hint ? (
        <p className={styles.fullHint} role="status">
          {t("lightbox.fullscreenHint")}
          {canDraw ? `   ${t("lightbox.fullscreenHintScribbles")}` : ""}
        </p>
      ) : null}
    </div>
  );
}
