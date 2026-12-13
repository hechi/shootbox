// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { Collection, CollectionAsset } from "@/api/types";
import { useT } from "@/i18n/provider";
import { collectionSummary } from "@/lib/collections";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useState, type FormEvent } from "react";
import styles from "./Collections.module.css";

/** Screen 24: the photos of one collection, with the shoot each comes from. */
export function CollectionView({
  collection,
  photos,
  nextCursor,
  covers,
}: {
  collection: Collection;
  photos: CollectionAsset[];
  nextCursor?: string | null;
  /** Fixed pictures for design checks, by asset id. */
  covers?: Record<string, string>;
}) {
  const t = useT();
  const router = useRouter();
  const [meta, setMeta] = useState(collection);
  const [items, setItems] = useState(photos);
  const [cursor, setCursor] = useState(nextCursor ?? null);
  const [renaming, setRenaming] = useState(false);
  const [name, setName] = useState(collection.name);
  const [asking, setAsking] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    /* eslint-disable react-hooks/set-state-in-effect -- follows the page the server sent */
    setMeta(collection);
    setItems(photos);
    setCursor(nextCursor ?? null);
    /* eslint-enable react-hooks/set-state-in-effect */
  }, [collection, photos, nextCursor]);

  const failed = () => setError(t("collections.failed"));

  const rename = async (e: FormEvent) => {
    e.preventDefault();
    setError(null);
    const res = await fetch(`/v1/collections/${meta.id}`, {
      method: "PATCH",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ name }),
    }).catch(() => null);
    if (res?.ok) {
      setMeta((await res.json()) as Collection);
      setRenaming(false);
      router.refresh();
      return;
    }
    setError(
      t(
        res?.status === 409
          ? "collections.nameTaken"
          : res?.status === 422
            ? "collections.nameInvalid"
            : "collections.failed",
      ),
    );
  };

  const remove = async (photo: CollectionAsset) => {
    setError(null);
    const res = await fetch(`/v1/collections/${meta.id}/assets/${photo.assetId}`, {
      method: "DELETE",
    }).catch(() => null);
    if (!res?.ok) return failed();
    setItems((list) => list.filter((p) => p.assetId !== photo.assetId));
    setMeta((m) => ({ ...m, photoCount: Math.max(0, m.photoCount - 1) }));
    router.refresh();
  };

  const more = async () => {
    if (!cursor) return;
    const res = await fetch(
      `/v1/collections/${meta.id}/assets?cursor=${encodeURIComponent(cursor)}`,
    ).catch(() => null);
    if (!res?.ok) return failed();
    const next = (await res.json()) as { items: CollectionAsset[]; nextCursor?: string | null };
    setItems((list) => [
      ...list,
      ...next.items.filter((n) => !list.some((x) => x.assetId === n.assetId)),
    ]);
    setCursor(next.nextCursor ?? null);
  };

  const purge = async () => {
    setError(null);
    const res = await fetch(`/v1/collections/${meta.id}`, { method: "DELETE" }).catch(() => null);
    if (!res?.ok) return failed();
    router.push("/collections");
  };

  return (
    <>
      <div className={styles.head}>
        <div>
          <Link href="/collections" className={styles.back}>
            {t("collection.back")}
          </Link>
          {renaming ? (
            <form className={styles.form} onSubmit={rename} style={{ marginTop: 8 }}>
              <input
                className={styles.input}
                value={name}
                aria-label={t("collections.name")}
                maxLength={100}
                autoFocus
                onChange={(e) => setName(e.currentTarget.value)}
              />
              <button type="submit" className={styles.primary} disabled={!name.trim()}>
                {t("collection.save")}
              </button>
              <button
                type="button"
                className={styles.secondary}
                onClick={() => {
                  setRenaming(false);
                  setName(meta.name);
                }}
              >
                {t("collections.cancel")}
              </button>
            </form>
          ) : (
            <h1 className={styles.oneTitle}>{meta.name}</h1>
          )}
          <p className={styles.subtitle}>{collectionSummary(t, meta)}</p>
        </div>
        <div className={styles.actions}>
          {renaming ? null : (
            <button type="button" className={styles.secondary} onClick={() => setRenaming(true)}>
              {t("collection.rename")}
            </button>
          )}
          <a
            className={`${styles.primary} ${meta.photoCount === 0 ? styles.disabled : ""}`}
            style={{ minWidth: 166 }}
            href={`/v1/collections/${meta.id}/download`}
            aria-disabled={meta.photoCount === 0}
          >
            {t("collection.download")}
          </a>
        </div>
      </div>
      {error ? (
        <p className={styles.problem} role="alert">
          {error}
        </p>
      ) : null}

      {items.length === 0 ? (
        <p className={styles.empty}>{t("collection.empty")}</p>
      ) : (
        <ul className={styles.photos}>
          {items.map((p) => {
            const cover = covers?.[p.assetId];
            return (
              <li key={p.assetId} className={styles.photo}>
                <Link
                  href={`/shoots/${p.shootId}/a/${p.assetId}`}
                  aria-label={t("collection.photo", { file: p.filename, shoot: p.shootName })}
                  className={styles.picture}
                  style={cover ? { background: cover } : undefined}
                >
                  {cover ? null : (
                    // eslint-disable-next-line @next/next/no-img-element -- the address is a redirect to a signed link
                    <img src={`/v1/assets/${p.assetId}/renditions/thumb`} alt="" loading="lazy" />
                  )}
                </Link>
                <span className={styles.file}>{p.filename}</span>
                <span className={styles.shoot}>{p.shootName}</span>
                <button
                  type="button"
                  className={styles.remove}
                  aria-label={t("collection.remove", { name: `${p.filename}, ${p.shootName}` })}
                  onClick={() => remove(p)}
                >
                  ×
                </button>
              </li>
            );
          })}
        </ul>
      )}
      {cursor ? (
        <p className={styles.more}>
          <button type="button" className={styles.secondary} onClick={more}>
            {t("collection.more")}
          </button>
        </p>
      ) : null}
      <p className={styles.note}>{t("collection.note")}</p>
      <div className={styles.danger}>
        {asking ? (
          <span className={styles.confirm} role="group" aria-label={t("collection.delete")}>
            {t("collection.confirmDelete", { name: meta.name })}
            <button type="button" className={styles.yes} onClick={purge}>
              {t("collection.confirmDeleteYes")}
            </button>
            <button type="button" className={styles.secondary} onClick={() => setAsking(false)}>
              {t("collections.cancel")}
            </button>
          </span>
        ) : (
          <button type="button" className={styles.dangerButton} onClick={() => setAsking(true)}>
            {t("collection.delete")}
          </button>
        )}
      </div>
    </>
  );
}
