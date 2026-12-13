// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import { useT } from "@/i18n/provider";
import type { Theme } from "@/api/types";
import { useRouter } from "next/navigation";
import styles from "./PreviewBar.module.css";

const back = "/settings/appearance";

/** The bar on the preview of the client view (screen 28): what is shown, and a way out. */
export function PreviewBar({ theme, accent }: { theme: Theme; accent: string }) {
  const t = useT();
  const router = useRouter();
  const close = () => {
    // a tab opened from the Appearance page can close itself, any other one goes back to the page
    window.close();
    setTimeout(() => router.push(back), 150);
  };
  return (
    <div className={styles.bar} role="region" aria-label={t("preview.label")}>
      <strong className={styles.title}>{t("preview.title")}</strong>
      <span className={styles.detail}>
        {t("preview.detail", { theme: t(`appearance.theme.${theme}`), accent })}
      </span>
      <button type="button" className={styles.close} onClick={close}>
        {t("preview.close")}
      </button>
    </div>
  );
}
