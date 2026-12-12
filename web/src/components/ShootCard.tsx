// SPDX-License-Identifier: AGPL-3.0-only
import type { Translate } from "@/i18n";
import { badgeOf, coverUrl, statusLineOf, type CardShoot } from "@/lib/shootCard";
import Link from "next/link";
import styles from "./ShootCard.module.css";

/** A shoot in the list: cover, name, client, and how it is going. */
export function ShootCard({
  t,
  shoot,
  gradient,
}: {
  t: Translate;
  shoot: CardShoot;
  /** A fixed cover for design checks: the top and the bottom color. Real shoots use their cover file. */
  gradient?: [string, string];
}) {
  const line = statusLineOf(shoot);
  const cover = coverUrl(shoot);
  const badge = badgeOf(shoot);
  return (
    <Link
      href={`/shoots/${shoot.id}`}
      className={`${styles.card} ${line.kind === "uploading" ? styles.withProgress : ""}`}
    >
      <div
        className={styles.cover}
        style={
          gradient ? { background: `linear-gradient(${gradient[0]}, ${gradient[1]})` } : undefined
        }
      >
        {!gradient && cover ? (
          // eslint-disable-next-line @next/next/no-img-element -- the address is a redirect to a signed link
          <img src={cover} alt="" loading="lazy" className={styles.image} />
        ) : null}
        {shoot.live ? (
          <span className={styles.live} role="img" aria-label={t("shoot.live")} />
        ) : null}
        {badge ? (
          <span className={`${styles.badge} ${styles[badge]}`}>{t(`shoot.badge.${badge}`)}</span>
        ) : null}
      </div>
      <div className={styles.body}>
        <h2 className={styles.name}>{shoot.name}</h2>
        <p className={styles.client}>
          {shoot.clientName || t("shoot.noClient")} · {t.plural("shoot.files", shoot.assetCount)}
        </p>
        <StatusText t={t} line={line} />
        {line.kind === "uploading" ? (
          <div
            className={styles.progress}
            role="progressbar"
            aria-valuemin={0}
            aria-valuemax={100}
            aria-valuenow={line.percent}
          >
            <div className={styles.progressFill} style={{ width: `${line.percent}%` }} />
          </div>
        ) : null}
      </div>
    </Link>
  );
}

function StatusText({ t, line }: { t: Translate; line: ReturnType<typeof statusLineOf> }) {
  switch (line.kind) {
    case "uploading":
      return <p className={styles.line}>{t("shoot.uploading", { percent: line.percent })}</p>;
    case "draft":
      return <p className={styles.line}>{t("shoot.draft")}</p>;
    case "password":
      return <p className={styles.line}>{t("shoot.password")}</p>;
    case "delivered":
      return (
        <p className={styles.line}>
          {t("shoot.delivered", { downloads: t.plural("shoot.downloads", line.downloads) })}
        </p>
      );
    case "activity":
      return (
        <p className={`${styles.line} ${styles.activity}`}>
          <span>{t.plural("shoot.likes", line.likes)}</span>
          <span>{t.plural("shoot.selected", line.selected)}</span>
          <span>{t.plural("shoot.comments", line.comments)}</span>
        </p>
      );
  }
}
