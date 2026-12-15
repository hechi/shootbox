// SPDX-License-Identifier: AGPL-3.0-only
import type { Translate } from "@/i18n";
import { initialOf } from "@/lib/clientGallery";
import styles from "./ClientHeader.module.css";
import { GuestMenu, type MenuPerson } from "./GuestMenu";

/** The photographer's brand, the shoot and who is picking (screen 07). */
export function ClientHeader({
  t,
  studioName,
  shootName,
  guestName,
  token,
  people,
  menuPreset,
}: {
  t: Translate;
  studioName?: string | null;
  shootName: string;
  guestName?: string;
  /** The link, and who joined it in this browser: the name opens the menu of screen 39. */
  token?: string;
  people?: MenuPerson[];
  /** For design checks: the menu open (screens 39 to 41). */
  menuPreset?: { view: "list" | "rename" | "leave"; name?: string };
}) {
  return (
    <header className={styles.bar}>
      <span className={styles.studio}>{studioName}</span>
      <span className={styles.shoot}>{shootName}</span>
      {token && people && people.length > 0 ? (
        <span className={styles.guest}>
          <GuestMenu
            token={token}
            people={people}
            initialView={menuPreset?.view}
            presetName={menuPreset?.name}
          />
        </span>
      ) : guestName ? (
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
