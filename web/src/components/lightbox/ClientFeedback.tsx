// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import type { AssetPicks, ColorLabel, Flag } from "@/api/types";
import { useT } from "@/i18n/provider";
import { labels, starsText } from "@/lib/gallery";
import styles from "./ClientFeedback.module.css";

const flagKeys = {
  yes: "gallery.filter.flagYes",
  maybe: "gallery.filter.flagMaybe",
  no: "gallery.filter.flagNo",
} as const;

const flagText = { yes: "Yes", maybe: "Maybe", no: "No" } as const;

/**
 * What the clients chose on this file (screen 29): the average rating, how many chose each color (with the names on
 * hover or focus), the hearts as a count, and for each client the rating and the answer. The team's own marks are
 * the panel above and are not part of it.
 */
export function ClientFeedback({ picks }: { picks: AssetPicks }) {
  const t = useT();
  const f = picks.feedback;
  const clients = picks.items.filter((i) => i.actorKind === "client");
  const quiet = picks.quiet ?? [];
  const total = f.clients ?? clients.length + quiet.length;
  const marked = Math.max(0, total - quiet.length);
  const namesFor = (l: ColorLabel) =>
    clients.filter((c) => c.state.labels?.includes(l)).map((c) => c.actor);
  if (total === 0 && clients.length === 0) return null;
  return (
    <section className={styles.block} aria-label={t("lightbox.clients")}>
      <div className={styles.head}>
        <h3 className={styles.title}>{t("lightbox.clients")}</h3>
        <span className={styles.of}>
          {t("lightbox.clients.of", { rated: marked, clients: total })}
        </span>
      </div>

      <div className={styles.average}>
        {f.rated > 0 ? (
          <>
            <span className={styles.number}>{f.average.toFixed(1)}</span>
            <span
              className={styles.stars}
              role="img"
              aria-label={t("lightbox.clients.average", { average: f.average.toFixed(1) })}
            >
              {starsText(f.average)}
            </span>
            <span className={styles.rated}>{t("lightbox.clients.rated", { count: f.rated })}</span>
          </>
        ) : (
          <span className={styles.rated}>{t("lightbox.clients.none")}</span>
        )}
      </div>

      <ul className={styles.colors} aria-label={t("lightbox.clients.colors")}>
        {labels.map((l) => {
          const count = f.labels[l] ?? 0;
          const names = namesFor(l);
          const raw = t(`label.${l}`);
          const name = raw.charAt(0).toUpperCase() + raw.slice(1);
          return (
            <li
              key={l}
              className={`${styles.color} ${count === 0 ? styles.none : ""}`}
              tabIndex={count > 0 ? 0 : -1}
              data-names={
                count > 0
                  ? t("lightbox.clients.who", { label: name, names: names.join(", ") })
                  : undefined
              }
              aria-label={
                count > 0
                  ? t("lightbox.clients.who", {
                      label: `${name} ${count}`,
                      names: names.join(", "),
                    })
                  : `${name} 0`
              }
            >
              <span
                className={styles.dot}
                style={{ background: `var(--label-${l})` }}
                aria-hidden="true"
              />
              <span className={styles.count} aria-hidden="true">
                {count}
              </span>
            </li>
          );
        })}
      </ul>

      <p className={styles.liked}>
        <span className={styles.heart} aria-hidden="true">
          ♥
        </span>
        {t("lightbox.clients.liked", { count: f.likes })}
      </p>

      <ul className={styles.people} aria-label={t("lightbox.clients.people")}>
        {clients.map((c) => (
          <li
            key={`${c.actor}-${c.state.assetId}-${c.state.updatedAt ?? ""}`}
            className={styles.person}
          >
            <span className={styles.name}>{c.actor}</span>
            <span className={styles.personStars}>
              {(c.state.stars ?? 0) > 0 ? starsText(c.state.stars ?? 0) : ""}
            </span>
            {c.state.flag ? (
              <span className={`${styles.chip} ${styles[c.state.flag as Flag]}`}>
                <span className={styles.visually}>{t(flagKeys[c.state.flag])}</span>
                <span aria-hidden="true">{flagText[c.state.flag]}</span>
              </span>
            ) : (
              <span />
            )}
          </li>
        ))}
        {quiet.map((name) => (
          <li key={`quiet-${name}`} className={`${styles.person} ${styles.quiet}`}>
            <span className={styles.name}>{name}</span>
            <span className={styles.none2}>{t("lightbox.clients.quiet")}</span>
          </li>
        ))}
      </ul>
    </section>
  );
}
