// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { Collection } from "@/api/types";
import { useT } from "@/i18n/provider";
import { bumped, menuPosition, type Box } from "@/lib/collections";
import { useEffect, useRef, useState, type FormEvent } from "react";
import styles from "./AddToCollection.module.css";

type Preset = { collections: Collection[]; memberOf: string[] };

/**
 * The menu a photo's "+" opens: the collections, a check where the photo is in one, and a way to make a new one.
 * For several files (the selection bar) it only adds: a check shows where they were just added.
 */
export function AddToCollection({
  assetIds,
  tile,
  onClose,
  preset,
}: {
  assetIds: string[];
  /** The picture the menu belongs to, in the window. */
  tile: Box;
  onClose: () => void;
  /** Fixed data for design checks: nothing is loaded. */
  preset?: Preset;
}) {
  const t = useT();
  const root = useRef<HTMLDivElement>(null);
  const [list, setList] = useState<Collection[] | null>(preset?.collections ?? null);
  const [member, setMember] = useState<Set<string>>(new Set(preset?.memberOf ?? []));
  const [error, setError] = useState<string | null>(null);
  const [making, setMaking] = useState(false);
  const [name, setName] = useState("");
  const [busy, setBusy] = useState(false);
  const [pos] = useState(() =>
    menuPosition(tile, { width: window.innerWidth, height: window.innerHeight }),
  );

  const single = assetIds.length === 1 ? assetIds[0]! : null;
  useEffect(() => {
    if (preset) return;
    let live = true;
    (async () => {
      const [all, mine] = await Promise.all([
        fetch("/v1/collections").catch(() => null),
        single ? fetch(`/v1/assets/${single}/collections`).catch(() => null) : null,
      ]);
      if (!live) return;
      if (!all?.ok || (single && !mine?.ok)) return setError(t("collect.failed"));
      setList(((await all.json()) as { items: Collection[] }).items);
      if (mine) {
        setMember(
          new Set(((await mine.json()) as { items: { id: string }[] }).items.map((c) => c.id)),
        );
      }
    })();
    return () => {
      live = false;
    };
  }, [single, preset, t]);

  useEffect(() => {
    const away = (e: PointerEvent) => {
      if (root.current && !root.current.contains(e.target as Node)) onClose();
    };
    const key = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    document.addEventListener("pointerdown", away);
    document.addEventListener("keydown", key);
    return () => {
      document.removeEventListener("pointerdown", away);
      document.removeEventListener("keydown", key);
    };
  }, [onClose]);

  const toggle = async (c: Collection) => {
    const inside = member.has(c.id);
    // several files are only added; taking them out again is done in the collection
    if (busy || (inside && !single)) return;
    setBusy(true);
    setError(null);
    const res = await (
      inside
        ? fetch(`/v1/collections/${c.id}/assets/${single}`, { method: "DELETE" })
        : fetch(`/v1/collections/${c.id}/assets`, {
            method: "POST",
            headers: { "content-type": "application/json" },
            body: JSON.stringify({ assetIds }),
          })
    ).catch(() => null);
    setBusy(false);
    if (!res?.ok) return setError(t("collect.failed"));
    setMember((m) => {
      const next = new Set(m);
      if (inside) next.delete(c.id);
      else next.add(c.id);
      return next;
    });
    // the server skips files that were in it already, so for several the count is loaded again later
    if (single) setList((l) => (l ? bumped(l, c.id, inside ? -1 : 1) : l));
  };

  const create = async (e: FormEvent) => {
    e.preventDefault();
    if (busy || !name.trim()) return;
    setBusy(true);
    setError(null);
    const made = await fetch("/v1/collections", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ name }),
    }).catch(() => null);
    if (!made?.ok) {
      setBusy(false);
      return setError(
        t(
          made?.status === 409
            ? "collections.nameTaken"
            : made?.status === 422
              ? "collections.nameInvalid"
              : "collect.failed",
        ),
      );
    }
    const c = (await made.json()) as Collection;
    const added = await fetch(`/v1/collections/${c.id}/assets`, {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ assetIds }),
    }).catch(() => null);
    setBusy(false);
    setList((l) => [{ ...c, photoCount: added?.ok ? assetIds.length : 0 }, ...(l ?? [])]);
    if (added?.ok) setMember((m) => new Set(m).add(c.id));
    else setError(t("collect.failed"));
    setMaking(false);
    setName("");
  };

  return (
    <div
      ref={root}
      className={styles.menu}
      style={{ left: pos.left, top: pos.top }}
      role="dialog"
      aria-label={t("collect.add")}
    >
      <h2 className={styles.title}>{t("collect.add")}</h2>
      {list === null && !error ? <p className={styles.quiet}>{t("collect.loading")}</p> : null}
      <ul className={styles.list}>
        {(list ?? []).map((c) => {
          const inside = member.has(c.id);
          return (
            <li key={c.id}>
              <button
                type="button"
                role="menuitemcheckbox"
                aria-checked={inside}
                className={`${styles.row} ${inside ? styles.in : ""}`}
                disabled={busy}
                onClick={() => toggle(c)}
              >
                <span className={styles.name}>{c.name}</span>
                {inside ? (
                  <span className={styles.check} aria-label={t("collect.in")}>
                    ✓
                  </span>
                ) : (
                  <span className={styles.count}>{c.photoCount}</span>
                )}
              </button>
            </li>
          );
        })}
      </ul>
      {error ? (
        <p className={styles.problem} role="alert">
          {error}
        </p>
      ) : null}
      <div className={styles.divider} />
      {making ? (
        <form className={styles.form} onSubmit={create}>
          <input
            className={styles.input}
            value={name}
            aria-label={t("collections.name")}
            placeholder={t("collections.name")}
            maxLength={100}
            autoFocus
            onChange={(e) => setName(e.currentTarget.value)}
          />
          <button type="submit" className={styles.go} disabled={busy || !name.trim()}>
            {t("collections.create")}
          </button>
        </form>
      ) : (
        <button type="button" className={styles.new} onClick={() => setMaking(true)}>
          + {t("collect.new")}
        </button>
      )}
    </div>
  );
}
