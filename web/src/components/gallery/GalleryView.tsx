// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import { useT } from "@/i18n/provider";
import { createContext, useContext, useEffect, useState, type ReactNode } from "react";
import styles from "./FilterPanel.module.css";

export type ViewSettings = { names: boolean; ratings: boolean };

const KEY = "sb.gallery.view";
const defaults: ViewSettings = { names: true, ratings: true };

type Ctx = { view: ViewSettings; set: (change: Partial<ViewSettings>) => void };
const ViewContext = createContext<Ctx>({ view: defaults, set: () => {} });

/** What the grid shows under each file. Kept in this browser only. */
export function GalleryViewProvider({ children }: { children: ReactNode }) {
  const [view, setView] = useState<ViewSettings>(defaults);
  useEffect(() => {
    try {
      const saved = JSON.parse(localStorage.getItem(KEY) ?? "null") as Partial<ViewSettings> | null;
      // eslint-disable-next-line react-hooks/set-state-in-effect -- the saved choice is only readable in the browser
      if (saved) setView({ ...defaults, ...saved });
    } catch {
      // a broken entry: keep the defaults
    }
  }, []);
  const set = (change: Partial<ViewSettings>) =>
    setView((current) => {
      const next = { ...current, ...change };
      try {
        localStorage.setItem(KEY, JSON.stringify(next));
      } catch {
        // private mode: the choice lasts for this page only
      }
      return next;
    });
  return <ViewContext.Provider value={{ view, set }}>{children}</ViewContext.Provider>;
}

export function useGalleryView() {
  return useContext(ViewContext);
}

export function ViewToggles() {
  const t = useT();
  const { view, set } = useGalleryView();
  return (
    <>
      <Toggle
        label={t("gallery.view.names")}
        on={view.names}
        onChange={(names) => set({ names })}
      />
      <Toggle
        label={t("gallery.view.ratings")}
        on={view.ratings}
        onChange={(ratings) => set({ ratings })}
      />
    </>
  );
}

function Toggle({
  label,
  on,
  onChange,
}: {
  label: string;
  on: boolean;
  onChange: (on: boolean) => void;
}) {
  return (
    <label className={styles.toggleRow}>
      <span>{label}</span>
      <input
        type="checkbox"
        role="switch"
        className={styles.toggle}
        checked={on}
        onChange={(e) => onChange(e.currentTarget.checked)}
      />
    </label>
  );
}
