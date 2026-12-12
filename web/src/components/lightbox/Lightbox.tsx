// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { Annotation, Asset, ColorLabel, Comment, Flag, ReviewTools, Shape } from "@/api/types";
import { useT } from "@/i18n/provider";
import { trayLabels } from "@/lib/clientGallery";
import { formatDuration } from "@/lib/gallery";
import { aspectOf, relativeTime, shortName } from "@/lib/lightbox";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useId, useRef, useState, type CSSProperties, type FormEvent } from "react";
import { Annotations } from "./Annotations";
import styles from "./Lightbox.module.css";

export type LightboxTheme = "dark" | "light-gray";

type Marks = { stars: number; label: ColorLabel | null; flag: Flag | null; liked: boolean };

const penColors = [
  { name: "red", value: "#e5483b" },
  { name: "yellow", value: "#ffd84d" },
  { name: "white", value: "#ffffff" },
] as const;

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
    label: r?.label ?? null,
    flag: r?.flag ?? null,
    liked: mode === "staff" ? Boolean(asset.review?.mine?.liked) : (asset.review?.likes ?? 0) > 0,
  };
}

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
  closeHref,
  tools,
  canDownload,
  versionsHref,
  gradients,
  initialPen = false,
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
  closeHref: string;
  tools: ReviewTools;
  canDownload: boolean;
  /** The photographer's way to the versions of the file (screen 13). */
  versionsHref?: string;
  /** Fixed pictures for design checks, by asset id. */
  gradients?: Record<string, [string, string]>;
  /** Start with the pen on, for design checks. */
  initialPen?: boolean;
}) {
  const t = useT();
  const router = useRouter();
  const keysId = useId();
  const [marks, setMarks] = useState<Marks>(() => marksOf(asset, mode));
  const [likes, setLikes] = useState(asset.review?.likes ?? 0);
  const [comments, setComments] = useState(initialComments);
  const [annotations, setAnnotations] = useState(initialAnnotations);
  const [mine, setMine] = useState<string[]>([]);
  const [pen, setPen] = useState(initialPen);
  const [penColor, setPenColor] = useState<string>(penColors[0].value);
  const [error, setError] = useState<string | null>(null);
  const [brightness, setBrightness] = useState(50);
  const root = useRef<HTMLDivElement>(null);
  const proof = theme === "light-gray";

  // another file: start from what the server sent for it
  useEffect(() => {
    /* eslint-disable react-hooks/set-state-in-effect -- follows the file the server sent */
    setMarks(marksOf(asset, mode));
    setLikes(asset.review?.likes ?? 0);
    setComments(initialComments);
    setAnnotations(initialAnnotations);
    setMine([]);
    setError(null);
    /* eslint-enable react-hooks/set-state-in-effect */
  }, [asset, mode, initialComments, initialAnnotations]);

  useEffect(() => {
    const raw = localStorage.getItem("sb.proof.brightness");
    const saved = raw === null ? NaN : Number(raw);
    if (!(saved >= 0 && saved <= 100)) return;
    // eslint-disable-next-line react-hooks/set-state-in-effect -- the saved choice is only readable in the browser
    setBrightness(saved);
  }, []);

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
      if (patch.label !== undefined) ok = (await put("label", { label: patch.label })) && ok;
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
      body: JSON.stringify({ shape }),
    }).catch(() => null);
    if (!res?.ok) {
      setError(t("lightbox.drawFailed"));
      return;
    }
    const made = (await res.json()) as Annotation;
    setAnnotations((a) => [...a, made]);
    setMine((m) => [...m, made.id]);
  };

  const undo = async () => {
    const last = mine[mine.length - 1];
    if (!last) return;
    const res = await fetch(`${api}/annotations/${last}`, { method: "DELETE" }).catch(() => null);
    if (res?.ok) {
      setAnnotations((a) => a.filter((x) => x.id !== last));
      setMine((m) => m.slice(0, -1));
    }
  };

  const send = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const form = e.currentTarget;
    const body = String(new FormData(form).get("body") ?? "").trim();
    if (!body) return;
    const res = await fetch(`${api}/assets/${asset.id}/comments`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ body }),
    }).catch(() => null);
    if (!res?.ok) {
      setError(t("lightbox.commentFailed"));
      return;
    }
    const made = (await res.json()) as Comment;
    setComments((c) => [...c, made]);
    form.reset();
  };

  // keys work anywhere in the lightbox, except while typing
  useEffect(() => {
    const onKey = (e: KeyboardEvent) => {
      const target = e.target as HTMLElement | null;
      if (
        target &&
        (target.tagName === "INPUT" || target.tagName === "TEXTAREA" || target.isContentEditable)
      )
        return;
      if (e.altKey || e.ctrlKey || e.metaKey) return;
      if (e.key === "ArrowLeft" && previousHref) router.push(previousHref);
      else if (e.key === "ArrowRight" && nextHref) router.push(nextHref);
      else if (e.key === "Escape") router.push(closeHref);
      else if (/^[0-5]$/.test(e.key) && tools.stars !== false) change({ stars: Number(e.key) });
      else if ((e.key === "h" || e.key === "H") && tools.likes !== false)
        change({ liked: !marks.liked });
      else if (labelKeys[e.key.toLowerCase()] && tools.colorLabels !== false) {
        const l = labelKeys[e.key.toLowerCase()]!;
        change({ label: marks.label === l ? null : l });
      } else return;
      e.preventDefault();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  });

  const aspect = aspectOf(asset);
  const gradient = gradients?.[asset.id];
  const media = (kind: string) => `${api}/assets/${asset.id}/renditions/${kind}`;
  const canDraw = tools.annotations !== false && !proof;

  return (
    <div
      ref={root}
      className={`${styles.box} ${proof ? styles.proof : ""}`}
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
        <Link href={closeHref} className={styles.close}>
          {t("lightbox.close")}
        </Link>
        <h1 className={styles.title}>
          {asset.filename}
          <span className={styles.position}>
            {t("lightbox.position", { index: index + 1, total })}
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

      <div className={styles.stage}>
        <div className={styles.fit} style={{ "--aspect": String(aspect) } as CSSProperties}>
          {gradient ? (
            <div
              className={styles.picture}
              style={{ background: `linear-gradient(${gradient[0]}, ${gradient[1]})` }}
            />
          ) : asset.kind === "video" ? (
            <video
              className={styles.picture}
              src={media("video-720p")}
              poster={media("poster")}
              controls
              preload="metadata"
              aria-label={t("gallery.video", { duration: formatDuration(asset.durationMs ?? 0) })}
            />
          ) : (
            // eslint-disable-next-line @next/next/no-img-element -- the address is a redirect to a signed link
            <img
              className={styles.picture}
              src={media("preview")}
              alt={t("lightbox.photo", { name: asset.filename })}
            />
          )}
          {asset.kind !== "video" ? (
            <Annotations
              items={annotations}
              aspect={aspect}
              drawing={pen}
              color={penColor}
              onDraw={draw}
            />
          ) : null}
          {canDraw && asset.kind !== "video" ? (
            <div className={styles.tools}>
              <button
                type="button"
                className={`${styles.tool} ${pen ? styles.toolOn : ""}`}
                aria-pressed={pen}
                onClick={() => setPen(!pen)}
              >
                {t("lightbox.pen")}
              </button>
              <button
                type="button"
                className={styles.tool}
                onClick={undo}
                disabled={mine.length === 0}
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
                    setPen(true);
                  }}
                />
              ))}
            </div>
          ) : null}
        </div>
      </div>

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
          <span className={styles.icc}>
            {asset.colorProfile
              ? t("lightbox.icc", { profile: asset.colorProfile })
              : t("lightbox.iccUnknown")}
          </span>
        </div>
      ) : null}

      <nav className={styles.strip} aria-label={t("lightbox.strip")}>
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
            </Link>
          );
        })}
        {previousHref ? (
          <Link href={previousHref} className={styles.hidden}>
            {t("lightbox.previous")}
          </Link>
        ) : null}
        {nextHref ? (
          <Link href={nextHref} className={styles.hidden}>
            {t("lightbox.next")}
          </Link>
        ) : null}
      </nav>

      <aside className={styles.panel}>
        <h2 className={styles.panelTitle}>{t("lightbox.feedback")}</h2>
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
                  className={`${styles.label} ${marks.label === l ? styles.labelOn : ""}`}
                  style={{ background: `var(--label-${l})` }}
                  aria-label={t("client.label", { label: t(`label.${l}`) })}
                  aria-pressed={marks.label === l}
                  onClick={() => change({ label: marks.label === l ? null : l })}
                />
              ))}
            </div>
          </section>
        ) : null}
        {tools.flags !== false || tools.likes !== false ? (
          <section>
            <h3 className={styles.section}>{t("lightbox.flag")}</h3>
            <div className={styles.flags}>
              {tools.flags !== false
                ? (["yes", "maybe", "no"] as const).map((f) => (
                    <button
                      key={f}
                      type="button"
                      className={`${styles.flag} ${marks.flag === f ? styles.flagOn : ""}`}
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
        {tools.comments !== false ? (
          <section className={styles.commentsSection}>
            <h3 className={`${styles.section} ${styles.strong}`}>{t("lightbox.comments")}</h3>
            <ol className={styles.comments}>
              {comments.length === 0 ? (
                <li className={styles.noComments}>{t("lightbox.noComments")}</li>
              ) : null}
              {comments.map((c) => (
                <li
                  key={c.id}
                  className={`${styles.comment} ${c.authorIsClient === false ? styles.team : ""} ${c.resolved ? styles.resolved : ""}`}
                >
                  <p className={styles.commentHead}>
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
                placeholder={t("lightbox.addComment")}
                aria-label={t("lightbox.addComment")}
                maxLength={4000}
                autoComplete="off"
              />
            </form>
          </section>
        ) : null}
        <p className={styles.error} role="status">
          {error}
        </p>
      </aside>
    </div>
  );
}
