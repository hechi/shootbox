// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { Asset } from "@/api/types";
import { useT } from "@/i18n/provider";
import { cleanTags, formatMoment, infoError, splitName, typeLabel } from "@/lib/files";
import { formatBytes } from "@/lib/format";
import { formatDay } from "@/lib/people";
import { useEffect, useId, useState, type FormEvent, type KeyboardEvent } from "react";
import styles from "./FileInfo.module.css";

type Problem = { code?: string; errors?: { field: string; code: string }[] };

/**
 * Screen 36: the file's name, caption and tags, which the team edits and saves together, what the file is, and the
 * way to remove it. The extension of the name stays as it is.
 */
export function FileInfo({
  asset,
  onSaved,
  onRemove,
  api = "/v1",
  preset,
}: {
  asset: Asset;
  /** For design checks (screen 36): a new name being typed. */
  preset?: { stem: string };
  onSaved: (asset: Asset) => void;
  onRemove: () => void;
  api?: string;
}) {
  const t = useT();
  const { stem: savedStem, ext } = splitName(asset.filename);
  const [stem, setStem] = useState(preset?.stem ?? savedStem);
  const [caption, setCaption] = useState(asset.caption ?? "");
  const [tags, setTags] = useState<string[]>(asset.tags ?? []);
  const [tagDraft, setTagDraft] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<{ text: string; bad: boolean } | null>(null);
  const ids = { name: useId(), caption: useId(), tag: useId(), nameHint: useId() };

  // another file, or the same one changed elsewhere: start from what the server has
  useEffect(() => {
    if (preset) return;
    /* eslint-disable react-hooks/set-state-in-effect -- follows the file the server sent */
    setStem(splitName(asset.filename).stem);
    setCaption(asset.caption ?? "");
    setTags(asset.tags ?? []);
    setTagDraft(null);
    /* eslint-enable react-hooks/set-state-in-effect */
  }, [preset, asset.id, asset.filename, asset.caption, asset.tags]);

  const filename = `${stem.trim()}${ext}`;
  const change: Record<string, unknown> = {};
  if (stem.trim() !== savedStem) change.filename = filename;
  if (caption.trim() !== (asset.caption ?? "")) change.caption = caption.trim() || null;
  if (JSON.stringify(cleanTags(tags)) !== JSON.stringify(asset.tags ?? [])) {
    change.tags = cleanTags(tags);
  }
  const dirty = Object.keys(change).length > 0;

  const addTag = () => {
    if (tagDraft !== null && tagDraft.trim()) setTags((list) => cleanTags([...list, tagDraft]));
    setTagDraft(null);
  };

  const save = async (e?: FormEvent) => {
    e?.preventDefault();
    if (busy || !dirty || !stem.trim()) return;
    setBusy(true);
    setMessage(null);
    const res = await fetch(`${api}/assets/${asset.id}`, {
      method: "PATCH",
      headers: { "content-type": "application/json" },
      body: JSON.stringify(change),
    }).catch(() => null);
    setBusy(false);
    if (res?.ok) {
      onSaved((await res.json()) as Asset);
      setMessage({ text: t("info.saved"), bad: false });
      return;
    }
    const problem = ((await res?.json().catch(() => null)) ?? {}) as Problem;
    const codes = [problem.code ?? "", ...(problem.errors ?? []).map((x) => x.code)];
    setMessage({ text: t(infoError(codes)), bad: true });
  };

  const onTagKey = (e: KeyboardEvent<HTMLInputElement>) => {
    if (e.key === "Enter") {
      e.preventDefault();
      addTag();
    } else if (e.key === "Escape") {
      e.preventDefault();
      e.stopPropagation();
      setTagDraft(null);
    }
  };

  const size = [
    asset.width && asset.height ? `${asset.width} × ${asset.height}` : null,
    asset.size !== undefined ? formatBytes(asset.size) : null,
  ]
    .filter(Boolean)
    .join(" · ");
  const details: [string, string][] = [
    [t("info.type"), typeLabel(t, asset)],
    [t("info.size"), size],
    [t("info.taken"), formatMoment(asset.capturedAt)],
    [t("info.profile"), asset.colorProfile ?? ""],
    [t("info.uploaded"), formatDay(asset.createdAt)],
    [
      t("info.version"),
      asset.currentRevision
        ? t("info.versionOf", { number: asset.currentRevision, count: asset.currentRevision })
        : "",
    ],
  ];

  return (
    <form className={styles.info} onSubmit={save}>
      <label className={styles.heading} htmlFor={ids.name}>
        {t("info.filename")}
      </label>
      <div className={styles.nameField}>
        <input
          id={ids.name}
          className={styles.nameInput}
          value={stem}
          maxLength={255 - ext.length}
          autoComplete="off"
          spellCheck={false}
          autoFocus={preset !== undefined}
          aria-describedby={ids.nameHint}
          onChange={(e) => setStem(e.currentTarget.value)}
        />
        {ext ? <span className={styles.ext}>{ext}</span> : null}
      </div>
      <p id={ids.nameHint} className={`${styles.hint} ${styles.nameHint}`}>
        {t("info.filenameHint")}
      </p>

      <label className={styles.heading} htmlFor={ids.caption}>
        {t("info.caption")}
      </label>
      <textarea
        id={ids.caption}
        className={styles.caption}
        value={caption}
        maxLength={1000}
        rows={2}
        onChange={(e) => setCaption(e.currentTarget.value)}
      />
      <p className={styles.hint}>{t("info.captionHint")}</p>

      <h3 className={styles.heading}>{t("info.tags")}</h3>
      <ul className={styles.tags}>
        {tags.map((tag) => (
          <li key={tag} className={styles.tag}>
            {tag}
            <button
              type="button"
              className={styles.untag}
              aria-label={t("info.removeTag", { tag })}
              onClick={() => setTags((list) => list.filter((x) => x !== tag))}
            >
              ×
            </button>
          </li>
        ))}
        <li>
          {tagDraft === null ? (
            tags.length < 20 ? (
              <button type="button" className={styles.addTag} onClick={() => setTagDraft("")}>
                {t("info.addTag")}
              </button>
            ) : null
          ) : (
            <input
              id={ids.tag}
              className={styles.tagInput}
              value={tagDraft}
              maxLength={40}
              autoFocus
              aria-label={t("info.newTag")}
              onChange={(e) => setTagDraft(e.currentTarget.value)}
              onKeyDown={onTagKey}
              onBlur={addTag}
            />
          )}
        </li>
      </ul>
      <p className={styles.hint}>{t("info.tagsHint")}</p>

      <h3 className={styles.heading}>{t("info.details")}</h3>
      <dl className={styles.details}>
        {details
          .filter(([, value]) => value)
          .map(([label, value]) => (
            <div key={label} className={styles.detail}>
              <dt>{label}</dt>
              <dd>{value}</dd>
            </div>
          ))}
      </dl>

      <p className={`${styles.message} ${message?.bad ? styles.bad : ""}`} role="status">
        {message?.text}
      </p>
      <div className={styles.footer}>
        <button type="button" className={styles.remove} onClick={onRemove}>
          {t("info.remove")}
        </button>
        <button type="submit" className={styles.save} disabled={busy || !dirty || !stem.trim()}>
          {busy ? t("info.saving") : t("info.save")}
        </button>
      </div>
    </form>
  );
}
