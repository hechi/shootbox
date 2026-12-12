// SPDX-License-Identifier: AGPL-3.0-only
import type { Theme } from "@/api/types";
import { onAccent } from "@/lib/brand";
import type { CSSProperties, ReactNode } from "react";
import styles from "./BrandScope.module.css";

/**
 * The look of a gallery for clients: the theme's values and the accent of the photographer. It wraps a whole page, so
 * every component below uses the tokens and none has a color of its own.
 */
export function BrandScope({
  theme,
  accent,
  children,
}: {
  theme: Theme;
  accent: string;
  children: ReactNode;
}) {
  return (
    <div
      data-theme={theme}
      className={styles.scope}
      style={{ "--accent": accent, "--on-accent": onAccent(accent) } as CSSProperties}
    >
      {children}
    </div>
  );
}
