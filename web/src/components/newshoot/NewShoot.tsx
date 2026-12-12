// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { Shoot } from "@/api/types";
import { useT } from "@/i18n/provider";
import { formatBytes } from "@/lib/format";
import {
  filesFromDrop,
  isWanted,
  runPool,
  uploadFile,
  UploadError,
  type UploadItem,
} from "@/lib/upload";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useRef, useState, type DragEvent, type FormEvent } from "react";
import styles from "./NewShoot.module.css";

type Mode = "collaboration" | "presentation";
type Phase = "form" | "creating" | "uploading" | "done";

const LANES = 3;
const VISIBLE = 4;

let nextId = 1;

/** Screen 04: name the shoot, drop the files, choose the mode. The files go up as soon as the shoot is made. */
export function NewShoot({
  preset,
}: {
  /** A state to start from, for design checks. */
  preset?: { items: UploadItem[]; phase: Phase; shootId: string; name: string; client: string };
}) {
  const t = useT();
  const router = useRouter();
  const [name, setName] = useState(preset?.name ?? "");
  const [client, setClient] = useState(preset?.client ?? "");
  const [mode, setMode] = useState<Mode>("collaboration");
  const [protect, setProtect] = useState(false);
  const [password, setPassword] = useState("");
  const [items, setItems] = useState<UploadItem[]>(preset?.items ?? []);
  const [phase, setPhase] = useState<Phase>(preset?.phase ?? "form");
  const [shootId, setShootId] = useState<string | null>(preset?.shootId ?? null);
  const [error, setError] = useState<string | null>(null);
  const [over, setOver] = useState(false);
  const input = useRef<HTMLInputElement>(null);
  const running = useRef(0);

  const patch = (id: number, change: Partial<UploadItem>) =>
    setItems((list) => list.map((i) => (i.id === id ? { ...i, ...change } : i)));

  const send = async (id: string, batch: UploadItem[]) => {
    running.current += 1;
    setPhase("uploading");
    await runPool(batch, LANES, async (item) => {
      patch(item.id, { state: "uploading", sent: 0 });
      try {
        await uploadFile(id, item.file, {
          fetch: (url, init) => fetch(url, init),
          onProgress: (sent) => patch(item.id, { sent }),
        });
        patch(item.id, { state: "done", sent: item.file.size });
      } catch (e) {
        patch(item.id, { state: "failed", error: e instanceof UploadError ? e.code : "network" });
      }
    });
    running.current -= 1;
    if (running.current === 0) setPhase("done");
  };

  const add = (files: File[]) => {
    const fresh = files
      .filter((f) => isWanted(f.name) && f.size > 0)
      .map((file): UploadItem => ({ id: nextId++, file, state: "queued", sent: 0 }));
    if (fresh.length === 0) return;
    setItems((list) => [...list, ...fresh]);
    if (shootId) void send(shootId, fresh);
  };

  const create = async (e: FormEvent) => {
    e.preventDefault();
    if (!name.trim() || phase !== "form") return;
    setPhase("creating");
    setError(null);
    const res = await fetch("/v1/shoots", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({
        name: name.trim(),
        mode,
        ...(client.trim() ? { clientName: client.trim() } : {}),
      }),
    }).catch(() => null);
    if (!res?.ok) {
      setPhase("form");
      setError(t("new.createFailed"));
      return;
    }
    const shoot = (await res.json()) as Shoot;
    setShootId(shoot.id);
    if (protect && password.length >= 6) {
      const link = await fetch(`/v1/shoots/${shoot.id}/shares`, {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ role: "client", password }),
      }).catch(() => null);
      if (!link?.ok) setError(t("new.shareFailed"));
    }
    if (items.length === 0) {
      router.push(`/shoots/${shoot.id}`);
      return;
    }
    await send(shoot.id, items);
  };

  // when everything is up and nothing failed, go to the shoot
  const failed = items.filter((i) => i.state === "failed");
  const done = items.filter((i) => i.state === "done").length;
  useEffect(() => {
    if (phase === "done" && shootId && failed.length === 0 && !error)
      router.push(`/shoots/${shootId}`);
  }, [phase, shootId, failed.length, error, router]);

  // leaving the page stops the uploads: ask first
  useEffect(() => {
    if (phase !== "uploading") return;
    const stop = (e: BeforeUnloadEvent) => {
      e.preventDefault();
    };
    window.addEventListener("beforeunload", stop);
    return () => window.removeEventListener("beforeunload", stop);
  }, [phase]);

  const onDrop = async (e: DragEvent) => {
    e.preventDefault();
    setOver(false);
    add(await filesFromDrop(e.dataTransfer));
  };

  const shown = [
    ...items.filter((i) => i.state === "done").slice(-1),
    ...items.filter((i) => i.state === "uploading"),
    ...items.filter((i) => i.state === "failed"),
    ...items.filter((i) => i.state === "queued"),
  ]
    .slice(0, VISIBLE)
    .sort((a, b) => a.id - b.id);
  const busy = phase === "creating" || phase === "uploading";
  const finished = phase === "done" && shootId !== null;

  return (
    <div className={styles.page}>
      <header className={styles.head}>
        <div>
          <h1 className={styles.title}>{t("new.title")}</h1>
          <p className={styles.subtitle}>{t("new.subtitle")}</p>
        </div>
        <Link href="/" className={styles.back}>
          {t("new.back")}
        </Link>
      </header>

      <div className={styles.columns}>
        <form className={styles.form} onSubmit={create}>
          <label className={styles.label} htmlFor="shoot-name">
            {t("new.name")}
          </label>
          <input
            id="shoot-name"
            className={styles.input}
            value={name}
            onChange={(e) => setName(e.currentTarget.value)}
            placeholder={t("new.namePlaceholder")}
            maxLength={200}
            required
            disabled={phase !== "form"}
            autoFocus
          />
          <label className={styles.label} htmlFor="shoot-client">
            {t("new.client")}
          </label>
          <input
            id="shoot-client"
            className={styles.input}
            value={client}
            onChange={(e) => setClient(e.currentTarget.value)}
            placeholder={t("new.clientPlaceholder")}
            maxLength={200}
            disabled={phase !== "form"}
          />

          <fieldset className={styles.modes} disabled={phase !== "form"}>
            <legend className={styles.label}>{t("new.mode")}</legend>
            {(["collaboration", "presentation"] as const).map((m) => (
              <label key={m} className={`${styles.mode} ${mode === m ? styles.modeOn : ""}`}>
                <input
                  type="radio"
                  name="mode"
                  className={styles.radio}
                  checked={mode === m}
                  onChange={() => setMode(m)}
                />
                <span className={styles.modeTitle}>{t(`new.mode.${m}`)}</span>
                <span className={styles.modeText}>{t(`new.mode.${m}.text`)}</span>
              </label>
            ))}
          </fieldset>

          <h2 className={`${styles.label} ${styles.security}`}>{t("new.security")}</h2>
          <label className={styles.toggleRow}>
            <span>{t("new.password")}</span>
            <input
              type="checkbox"
              role="switch"
              className={styles.toggle}
              checked={protect}
              onChange={(e) => setProtect(e.currentTarget.checked)}
              disabled={phase !== "form"}
            />
          </label>
          {protect ? (
            <div className={styles.passwordRow}>
              <input
                type="password"
                className={styles.input}
                value={password}
                onChange={(e) => setPassword(e.currentTarget.value)}
                placeholder={t("new.passwordField")}
                aria-label={t("new.passwordField")}
                autoComplete="new-password"
                minLength={6}
                maxLength={256}
                required
                disabled={phase !== "form"}
              />
              <p className={styles.hint}>{t("new.passwordHint")}</p>
            </div>
          ) : null}

          <p className={styles.error} role="alert">
            {error}
          </p>
          {finished ? (
            <Link href={`/shoots/${shootId}`} className={styles.create}>
              {t("new.open")}
            </Link>
          ) : (
            <button type="submit" className={styles.create} disabled={busy || !name.trim()}>
              {phase === "creating"
                ? t("new.creating")
                : phase === "uploading"
                  ? t("new.uploadingButton")
                  : t("new.create")}
            </button>
          )}
        </form>

        <div className={styles.right}>
          <div
            className={`${styles.drop} ${over ? styles.dropOver : ""}`}
            onDragOver={(e) => {
              e.preventDefault();
              setOver(true);
            }}
            onDragLeave={() => setOver(false)}
            onDrop={onDrop}
          >
            <h2 className={styles.dropTitle}>{t("new.dropTitle")}</h2>
            <p className={styles.dropHint}>{t("new.dropHint")}</p>
            <button type="button" className={styles.choose} onClick={() => input.current?.click()}>
              {t("new.choose")}
            </button>
            <input
              ref={input}
              type="file"
              multiple
              className={styles.hidden}
              aria-label={t("new.chooseLabel")}
              onChange={(e) => {
                add([...(e.currentTarget.files ?? [])]);
                e.currentTarget.value = "";
              }}
            />
          </div>

          {items.length > 0 ? (
            <section aria-live="polite">
              {shootId ? (
                <h2 className={styles.uploading}>
                  {t(phase === "done" ? "new.uploadedWord" : "new.uploadingWord")}
                  <span className={styles.progress}>
                    {t("new.progress", { done, total: items.length })}
                  </span>
                </h2>
              ) : (
                <p className={styles.queued}>{t("new.queued", { count: items.length })}</p>
              )}
              <ul className={styles.files}>
                {shown.map((i) => (
                  <li key={i.id}>
                    <p className={styles.fileName}>
                      {i.file.name}
                      <span className={styles.size}>{formatBytes(i.file.size)}</span>
                    </p>
                    <div
                      className={styles.track}
                      role="progressbar"
                      aria-label={i.file.name}
                      aria-valuemin={0}
                      aria-valuemax={100}
                      aria-valuenow={Math.round((i.sent / i.file.size) * 100)}
                    >
                      <div
                        className={`${styles.fill} ${i.state === "done" ? styles.fillDone : ""} ${i.state === "failed" ? styles.fillFailed : ""}`}
                        style={{
                          width: `${i.state === "done" ? 100 : Math.max(0, Math.min(100, (i.sent / i.file.size) * 100))}%`,
                        }}
                      />
                    </div>
                    {i.state === "failed" ? (
                      <p className={styles.fileError} role="alert">
                        {t("new.fileFailed", { reason: reasonOf(t, i.error) })}
                      </p>
                    ) : null}
                  </li>
                ))}
              </ul>
              {failed.length > 0 && phase === "done" ? (
                <p className={styles.fileError} role="alert">
                  {t.plural("new.failedCount", failed.length)}
                </p>
              ) : null}
            </section>
          ) : null}
          <p className={styles.note}>{t("new.note")}</p>
        </div>
      </div>
    </div>
  );
}

function reasonOf(t: ReturnType<typeof useT>, code: string | undefined): string {
  if (code === "http.415" || code?.startsWith("upload.type") || code?.includes("unsupported"))
    return t("new.reason.415");
  if (code === "network" || !code) return t("new.reason.network");
  return t("new.reason.other", { code });
}
