// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import { createContext, useContext, useMemo, type ReactNode } from "react";
import { createT, type Messages, type Translate } from "./index";

const Context = createContext<Translate | null>(null);

/** Gives client components the texts of the page's language. */
export function I18nProvider({
  locale,
  messages,
  children,
}: {
  locale: string;
  messages: Messages;
  children: ReactNode;
}) {
  const t = useMemo(() => createT(locale, messages), [locale, messages]);
  return <Context value={t}>{children}</Context>;
}

export function useT(): Translate {
  const t = useContext(Context);
  if (!t) throw new Error("useT needs an I18nProvider above it");
  return t;
}
