// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import { useT } from "@/i18n/provider";
import Link from "next/link";
import styles from "./SettingsLinks.module.css";

/** The pages under Settings. The way back to the shoots is the sidebar. */
export function SettingsLinks({ current }: { current: "integrations" | "appearance" | "team" }) {
  const t = useT();
  return (
    <>
      {(["integrations", "appearance", "team"] as const).map((page) => (
        <Link
          key={page}
          href={`/settings/${page}`}
          className={`${styles.link} ${page === current ? styles.current : ""}`}
          aria-current={page === current ? "page" : undefined}
        >
          {t(`settings.${page}`)}
        </Link>
      ))}
    </>
  );
}
