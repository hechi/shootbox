// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { ApiKey, ApiKeyCreated, ApiScope } from "@/api/types";
import { useT } from "@/i18n/provider";
import { cliLines, keyTime, labelMapping, scopeText, scopes } from "@/lib/integrations";
import Link from "next/link";
import { SettingsLinks } from "../settings/SettingsLinks";
import { useRef, useState, type FormEvent } from "react";
import styles from "./Integrations.module.css";

const later = ["cli", "webhooks", "darktable", "lightcraft"] as const;

/** Screen 15: keys for the command line and plugins, and how marks map to Darktable. */
export function Integrations({
  keys: initial,
  origin,
  now,
}: {
  keys: ApiKey[];
  /** The address of this server, for the command line card. */
  origin: string;
  /** A fixed time for design checks. */
  now?: string;
}) {
  const t = useT();
  const [keys, setKeys] = useState(initial);
  const [form, setForm] = useState(false);
  const [created, setCreated] = useState<ApiKeyCreated | null>(null);
  const [copied, setCopied] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const nameInput = useRef<HTMLInputElement>(null);
  const at = now ? new Date(now) : undefined;

  const create = async (e: FormEvent<HTMLFormElement>) => {
    e.preventDefault();
    const data = new FormData(e.currentTarget);
    const granted = scopes.filter((s) => data.get(`scope-${s}`) === "on");
    setBusy(true);
    setError(null);
    const res = await fetch("/v1/api-keys", {
      method: "POST",
      headers: { "content-type": "application/json" },
      body: JSON.stringify({ name: String(data.get("name") ?? "").trim(), scopes: granted }),
    }).catch(() => null);
    setBusy(false);
    if (!res?.ok) {
      setError(t("int.keys.form.failed"));
      return;
    }
    const made = (await res.json()) as ApiKeyCreated;
    setCreated(made);
    setCopied(false);
    setForm(false);
    setKeys((k) => [made, ...k]);
  };

  const revoke = async (key: ApiKey) => {
    setError(null);
    const res = await fetch(`/v1/api-keys/${key.id}`, { method: "DELETE" }).catch(() => null);
    if (!res?.ok) {
      setError(t("int.keys.revokeFailed"));
      return;
    }
    setKeys((k) => k.filter((x) => x.id !== key.id));
    if (created?.id === key.id) setCreated(null);
  };

  const copy = async () => {
    if (!created) return;
    try {
      await navigator.clipboard.writeText(created.secret);
      setCopied(true);
    } catch {
      nameInput.current?.focus();
    }
  };

  return (
    <div className={styles.page}>
      <header className={styles.head}>
        <div>
          <h1 className={styles.title}>{t("int.title")}</h1>
          <p className={styles.subtitle}>{t("int.subtitle")}</p>
        </div>
        <nav className={styles.links}>
          <SettingsLinks current="integrations" />
          <Link href="/" className={styles.back}>
            {t("int.back")}
          </Link>
        </nav>
      </header>

      <div className={styles.tabs} role="tablist" aria-label={t("int.tabs")}>
        <button
          type="button"
          role="tab"
          aria-selected="true"
          className={`${styles.tab} ${styles.tabOn}`}
        >
          {t("int.tab.keys")}
        </button>
        {later.map((tab) => (
          <button
            key={tab}
            type="button"
            role="tab"
            aria-selected="false"
            aria-disabled="true"
            title={t("int.tab.later")}
            className={styles.tab}
          >
            {t(`int.tab.${tab}`)}
          </button>
        ))}
      </div>

      <div className={styles.grid}>
        <section className={`${styles.card} ${styles.keys}`} aria-labelledby="keys-title">
          <div className={styles.cardHead}>
            <h2 id="keys-title" className={styles.cardTitle}>
              {t("int.keys.title")}
            </h2>
            <button
              type="button"
              className={styles.newKey}
              onClick={() => setForm(true)}
              disabled={form}
            >
              {t("int.keys.new")}
            </button>
          </div>

          {created ? (
            <div className={styles.secret} role="status">
              <p className={styles.secretText}>{t("int.keys.created")}</p>
              <code className={styles.secretValue}>{created.secret}</code>
              <span className={styles.secretActions}>
                <button type="button" className={styles.small} onClick={copy}>
                  {copied ? t("int.keys.copied") : t("int.keys.copy")}
                </button>
                <button type="button" className={styles.small} onClick={() => setCreated(null)}>
                  {t("int.keys.done")}
                </button>
              </span>
            </div>
          ) : null}

          {form ? (
            <form className={styles.form} onSubmit={create}>
              <label className={styles.field}>
                {t("int.keys.form.name")}
                <input
                  ref={nameInput}
                  name="name"
                  className={styles.input}
                  placeholder={t("int.keys.form.placeholder")}
                  maxLength={100}
                  required
                  autoFocus
                />
              </label>
              <fieldset className={styles.scopes}>
                <legend>{t("int.keys.form.scopes")}</legend>
                {scopes.map((s: ApiScope) => (
                  <label key={s} className={styles.scope}>
                    <input type="checkbox" name={`scope-${s}`} defaultChecked={s !== "labels"} />
                    <span>
                      <b>{t(`int.scope.${s}`)}</b> {t(`int.scope.${s}.hint`)}
                    </span>
                  </label>
                ))}
              </fieldset>
              <span className={styles.formActions}>
                <button type="submit" className={styles.makeKey} disabled={busy}>
                  {t("int.keys.form.create")}
                </button>
                <button type="button" className={styles.small} onClick={() => setForm(false)}>
                  {t("int.keys.form.cancel")}
                </button>
              </span>
            </form>
          ) : null}

          {keys.length === 0 ? (
            <p className={styles.none}>{t("int.keys.none")}</p>
          ) : (
            <table className={styles.table}>
              <thead>
                <tr>
                  <th scope="col">{t("int.keys.name")}</th>
                  <th scope="col">{t("int.keys.scope")}</th>
                  <th scope="col">{t("int.keys.lastUsed")}</th>
                  <td />
                </tr>
              </thead>
              <tbody>
                {keys.map((k) => (
                  <tr key={k.id}>
                    <th scope="row">{k.name}</th>
                    <td>{scopeText(t, k.scopes)}</td>
                    <td>{keyTime(t, k.lastUsedAt, at)}</td>
                    <td className={styles.revokeCell}>
                      <button
                        type="button"
                        className={styles.revoke}
                        aria-label={t("int.keys.revokeNamed", { name: k.name })}
                        onClick={() => revoke(k)}
                      >
                        {t("int.keys.revoke")}
                      </button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          )}
          <p className={styles.note}>{t("int.keys.note")}</p>
          <p className={styles.error} role="alert">
            {error}
          </p>
        </section>

        <section className={`${styles.card} ${styles.cli}`} aria-labelledby="cli-title">
          <h2 id="cli-title" className={styles.cardTitle}>
            {t("int.cli.title")}
          </h2>
          <pre className={styles.code}>
            {cliLines(origin).map((l, i) => (
              <span key={i} className={l.output ? styles.output : undefined}>
                {l.text}
                {"\n"}
              </span>
            ))}
          </pre>
        </section>

        <section className={`${styles.card} ${styles.mapping}`} aria-labelledby="map-title">
          <div className={styles.cardHead}>
            <h2 id="map-title" className={styles.cardTitle}>
              {t("int.map.title")}
            </h2>
            <span className={styles.badge}>{t("int.map.badge")}</span>
          </div>
          <ul className={styles.map}>
            {labelMapping.map((l) => (
              <li key={l}>
                <span
                  className={styles.mapDot}
                  style={{ background: `var(--label-${l})` }}
                  aria-hidden="true"
                />
                <span className={styles.mapName}>{t(`label.${l}`)}</span>
                <span className={styles.arrow} role="img" aria-label={t("int.map.arrow")}>
                  ↔
                </span>
                <span>{t("int.map.darktable", { label: t(`label.${l}`) })}</span>
              </li>
            ))}
          </ul>
          <p className={styles.mapNote}>{t("int.map.note")}</p>
        </section>

        <section className={`${styles.card} ${styles.sync}`} aria-labelledby="sync-title">
          <h2 id="sync-title" className={styles.cardTitle}>
            {t("int.sync.title")}
          </h2>
          <dl className={styles.rules}>
            <dt>{t("int.sync.every")}</dt>
            <dd>{t("int.sync.everyValue")}</dd>
            <dt>{t("int.sync.conflict")}</dt>
            <dd>{t("int.sync.conflictValue")}</dd>
            <dt>{t("int.sync.win")}</dt>
            <dd>{t("int.sync.winValue")}</dd>
            <dt>{t("int.sync.notify")}</dt>
            <dd>{t("int.sync.notifyValue")}</dd>
          </dl>
        </section>
      </div>
    </div>
  );
}
