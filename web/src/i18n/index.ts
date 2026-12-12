// SPDX-License-Identifier: AGPL-3.0-only
import { en } from "./en";

export type MessageKey = keyof typeof en;
export type Messages = Record<MessageKey, string>;
type PluralBase = Extract<MessageKey, `${string}.one`> extends `${infer B}.one` ? B : never;
type Vars = Record<string, string | number>;

export const defaultLocale = "en";

const catalogs: Record<string, Messages> = { en };

export function isLocale(value: string | undefined): value is string {
  return value !== undefined && value in catalogs;
}

export function messagesFor(locale: string): Messages {
  return catalogs[locale] ?? en;
}

/** Fills `{name}` places. A place without a value stays as it is, so a missing value is easy to see. */
export function format(template: string, vars?: Vars): string {
  if (!vars) return template;
  return template.replace(/\{(\w+)\}/g, (whole, name: string) => String(vars[name] ?? whole));
}

export type Translate = {
  (key: MessageKey, vars?: Vars): string;
  /** Picks the `.one` or `.other` text for a number, by the rules of the language. */
  plural(base: PluralBase, count: number, vars?: Vars): string;
};

export function createT(locale: string, messages: Messages = messagesFor(locale)): Translate {
  const rules = new Intl.PluralRules(locale);
  const t = ((key: MessageKey, vars?: Vars) => format(messages[key], vars)) as Translate;
  t.plural = (base, count, vars) => {
    const form = rules.select(count) === "one" ? "one" : "other";
    return format(messages[`${base}.${form}` as MessageKey], { count, ...vars });
  };
  return t;
}
