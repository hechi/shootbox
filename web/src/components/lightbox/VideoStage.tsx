// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { Annotation, Asset, Comment } from "@/api/types";
import { useT } from "@/i18n/provider";
import { formatDuration } from "@/lib/gallery";
import {
  dragRange,
  fraction,
  markers,
  nextSpeed,
  visibleAnnotations,
  type Range,
} from "@/lib/video";
import { useRef, useState, type PointerEvent, type RefObject } from "react";
import { Annotations } from "./Annotations";
import styles from "./Lightbox.module.css";

/**
 * The player of screen 18: the clip with the drawings that belong to this moment, and the controls under it with
 * the track. Dragging on the track selects a section; the comment field then sends it as a timecode range.
 */
export function VideoStage({
  asset,
  src,
  poster,
  gradient,
  videoRef,
  comments,
  annotations,
  timeMs,
  onTime,
  selection,
  onSelect,
  initialPlaying = false,
}: {
  asset: Asset;
  src: string;
  poster: string;
  /** A fixed picture instead of the clip, for design checks. */
  gradient?: [string, string];
  videoRef: RefObject<HTMLVideoElement | null>;
  comments: Comment[];
  annotations: Annotation[];
  timeMs: number;
  onTime: (ms: number) => void;
  selection: Range | null;
  onSelect: (range: Range | null) => void;
  initialPlaying?: boolean;
}) {
  const t = useT();
  const track = useRef<HTMLDivElement>(null);
  const [playing, setPlaying] = useState(initialPlaying);
  const [rate, setRate] = useState(1);
  const [muted, setMuted] = useState(false);
  const [dragFrom, setDragFrom] = useState<number | null>(null);
  const [dragTo, setDragTo] = useState<number | null>(null);
  const duration = asset.durationMs ?? 0;
  const aspect = asset.width && asset.height ? asset.width / asset.height : 16 / 9;

  const seek = (ms: number) => {
    const at = Math.max(0, Math.min(ms, duration));
    if (videoRef.current) videoRef.current.currentTime = at / 1000;
    onTime(at);
  };
  const toggle = () => {
    const v = videoRef.current;
    if (!v) return setPlaying(!playing);
    if (v.paused) void v.play().catch(() => setPlaying(false));
    else v.pause();
  };
  const at = (e: PointerEvent<HTMLDivElement>) => {
    const box = track.current!.getBoundingClientRect();
    return Math.min(1, Math.max(0, (e.clientX - box.left) / box.width));
  };
  const finishDrag = () => {
    if (dragFrom === null || dragTo === null) return;
    const range = dragRange(dragFrom, dragTo, duration);
    setDragFrom(null);
    setDragTo(null);
    if (range) {
      onSelect(range);
      seek(range.startMs);
    } else {
      onSelect(null);
      seek(dragFrom * duration);
    }
  };

  const shown = visibleAnnotations(annotations, timeMs);
  const notes = shown.filter((a) => a.timecode);
  const live = dragFrom !== null && dragTo !== null ? dragRange(dragFrom, dragTo, duration) : null;
  const range = live ?? selection;
  const rangeEnd = range?.endMs ?? range?.startMs ?? 0;
  const progress = fraction(timeMs, duration);
  const fullscreen = () => {
    const el = videoRef.current?.parentElement;
    if (!el) return;
    if (document.fullscreenElement) void document.exitFullscreen();
    else void el.requestFullscreen?.();
  };

  return (
    <>
      <div className={styles.player}>
        {gradient ? (
          <div
            className={styles.clip}
            style={{ background: `linear-gradient(${gradient[0]}, ${gradient[1]})` }}
          />
        ) : (
          <video
            ref={videoRef}
            className={styles.clip}
            src={src}
            poster={poster}
            preload="metadata"
            playsInline
            muted={muted}
            aria-label={t("gallery.video", { duration: formatDuration(duration) })}
            onClick={toggle}
            onPlay={() => setPlaying(true)}
            onPause={() => setPlaying(false)}
            onTimeUpdate={(e) => onTime(Math.round(e.currentTarget.currentTime * 1000))}
            onRateChange={(e) => setRate(e.currentTarget.playbackRate)}
          />
        )}
        <Annotations
          items={shown}
          aspect={aspect}
          drawing={false}
          color="#e5483b"
          onDraw={() => undefined}
        />
        {notes[0]?.timecode ? (
          <span className={styles.timeChip}>
            {t("video.annotationAt", { time: formatDuration(notes[0].timecode.startMs) })}
          </span>
        ) : null}
      </div>

      <div className={styles.controls}>
        <div className={styles.transport}>
          <button
            type="button"
            className={styles.playButton}
            aria-label={playing ? t("video.pause") : t("video.play")}
            onClick={toggle}
          >
            {playing ? "Ⅱ" : "▶"}
          </button>
          <span className={styles.clock}>
            {t("video.time", { now: formatDuration(timeMs), total: formatDuration(duration) })}
          </span>
          <div className={styles.trackBox}>
            {markers(comments, annotations, duration).map((m) => (
              <span
                key={m.id}
                className={`${styles.marker} ${m.kind === "annotation" ? styles.markerRed : styles.markerBlue}`}
                style={{ left: `${m.at * 100}%` }}
              />
            ))}
            <div
              ref={track}
              className={styles.track}
              role="slider"
              tabIndex={0}
              aria-label={t("video.track")}
              aria-valuemin={0}
              aria-valuemax={Math.round(duration / 1000)}
              aria-valuenow={Math.round(timeMs / 1000)}
              aria-valuetext={t("video.time", {
                now: formatDuration(timeMs),
                total: formatDuration(duration),
              })}
              onKeyDown={(e) => {
                if (e.key === "ArrowLeft") seek(timeMs - 5000);
                else if (e.key === "ArrowRight") seek(timeMs + 5000);
                else return;
                e.preventDefault();
              }}
              onPointerDown={(e) => {
                e.currentTarget.setPointerCapture(e.pointerId);
                setDragFrom(at(e));
                setDragTo(at(e));
              }}
              onPointerMove={(e) => {
                if (dragFrom !== null) setDragTo(at(e));
              }}
              onPointerUp={finishDrag}
              onPointerCancel={() => {
                setDragFrom(null);
                setDragTo(null);
              }}
            >
              <span className={styles.rail} />
              {range ? (
                <span
                  className={styles.range}
                  style={{
                    left: `${fraction(range.startMs, duration) * 100}%`,
                    width: `${(fraction(rangeEnd, duration) - fraction(range.startMs, duration)) * 100}%`,
                  }}
                />
              ) : null}
              <span className={styles.progress} style={{ width: `${progress * 100}%` }} />
              <span className={styles.playhead} style={{ left: `${progress * 100}%` }} />
            </div>
          </div>
          <span className={styles.options}>
            <button
              type="button"
              className={styles.option}
              onClick={() => {
                const next = nextSpeed(rate);
                setRate(next);
                if (videoRef.current) videoRef.current.playbackRate = next;
              }}
            >
              {t("video.speed", { rate })}
            </button>
            <span className={styles.option}>{t("video.quality")}</span>
            <button
              type="button"
              className={styles.option}
              aria-pressed={muted}
              onClick={() => setMuted(!muted)}
            >
              {t("video.volume")}
            </button>
            <button type="button" className={styles.option} onClick={fullscreen}>
              {t("video.full")}
            </button>
          </span>
        </div>
        <p className={styles.videoHelp}>{t("video.help")}</p>
      </div>
    </>
  );
}
