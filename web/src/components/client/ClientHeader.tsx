// SPDX-License-Identifier: AGPL-3.0-only
import type { Translate } from "@/i18n";
import { initialOf } from "@/lib/clientGallery";
import styles from "./ClientHeader.module.css";

/** The photographer's brand, the shoot and who is picking (screen 07). */
export function ClientHeader({
  t,
  studioName,
  shootName,
  guestName,
}: {
  t: Translate;
  studioName?: string | null;
  shootName: string;
  guestName?: string;
}) {
  return (
    <header className={styles.bar}>
      <span className={styles.studio}>{studioName}</span>
      <span className={styles.shoot}>{shootName}</span>
      {guestName ? (
        <span className={styles.guest} title={t("client.you", { name: guestName })}>
          <span className={styles.avatar} aria-hidden="true">
            {initialOf(guestName)}
          </span>
          <span>{guestName}</span>
        </span>
      ) : null}
    </header>
  );
}
