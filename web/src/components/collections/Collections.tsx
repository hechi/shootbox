// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { Collection } from "@/api/types";
import { useT } from "@/i18n/provider";
import { collectionLine } from "@/lib/collections";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { useState, type FormEvent } from "react";
import styles from "./Collections.module.css";

const COVERS = 4;

/** Screen 23: the collections as cards with four of their photos. */
export function Collections({
  items,
  unavailable = false,
  now,
  covers,
}: {
  items: Collection[];
  /** The person works on single shoots only and has no collections. */
  unavailable?: boolean;
  /** A fixed time for design checks. */
  now?: string;
  /** Fixed pictures for design checks, by collection id. */
  covers?: Record<string, string[]>;
}) {
  const t = useT();
  const router = useRouter();
  const [making, setMaking] = useState(false);
  const [name, setName] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const at = now ? new Date(now) : undefined;

  const create = async (e: FormEvent) => {
    e.preventDefault();
    if (busy) return;
    setBusy(true);
    setError(null);
    const res = await fetch("/v1/collections", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ name }),
    }).catch(() => null);
    setBusy(false);
    if (res?.ok) {
      const made = (await res.json()) as Collection;
      router.push(`/collections/${made.id}`);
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

  return (
    <>
      <div className={styles.head}>
        <div>
          <h1 className={styles.title}>{t("collections.title")}</h1>
          <p className={styles.subtitle}>{t("collections.subtitle")}</p>
        </div>
        {unavailable ? null : making ? (
          <form className={styles.form} onSubmit={create}>
            <input
              className={styles.input}
              value={name}
              placeholder={t("collections.name")}
              aria-label={t("collections.name")}
              maxLength={100}
              autoFocus
              onChange={(e) => setName(e.currentTarget.value)}
            />
            <button type="submit" className={styles.primary} disabled={busy || !name.trim()}>
              {t("collections.create")}
            </button>
            <button type="button" className={styles.secondary} onClick={() => setMaking(false)}>
              {t("collections.cancel")}
            </button>
          </form>
        ) : (
          <button
            type="button"
            className={styles.primary}
            style={{ minWidth: 160 }}
            onClick={() => setMaking(true)}
          >
            {t("collections.new")}
          </button>
        )}
      </div>
      {error ? (
        <p className={styles.problem} role="alert">
          {error}
        </p>
      ) : null}

      {unavailable ? (
        <p className={styles.empty}>{t("collections.unavailable")}</p>
      ) : items.length === 0 ? (
        <p className={styles.empty}>{t("collections.empty")}</p>
      ) : (
        <ul className={styles.cards}>
          {items.map((c) => {
            const pictures =
              covers?.[c.id] ?? c.coverAssetIds.map((id) => `/v1/assets/${id}/renditions/thumb`);
            return (
              <li key={c.id}>
                <Link href={`/collections/${c.id}`} className={styles.card}>
                  <span
                    className={styles.mosaic}
                    role="img"
                    aria-label={t("collections.cover", { name: c.name })}
                  >
                    {Array.from({ length: COVERS }, (_, i) => {
                      const src = pictures[i];
                      if (!src) return <span key={i} className={styles.mosaicCell} />;
                      return src.startsWith("#") ? (
                        <span key={i} className={styles.mosaicCell} style={{ background: src }} />
                      ) : (
                        // eslint-disable-next-line @next/next/no-img-element -- the address is a redirect to a signed link
                        <img
                          key={i}
                          src={src}
                          alt=""
                          loading="lazy"
                          className={styles.mosaicCell}
                        />
                      );
                    })}
                  </span>
                  <span className={styles.cardText}>
                    <span className={styles.name}>{c.name}</span>
                    <span className={styles.line}>{collectionLine(t, c, at)}</span>
                  </span>
                </Link>
              </li>
            );
          })}
        </ul>
      )}
      <p className={styles.note}>{t("collections.note")}</p>
    </>
  );
}
