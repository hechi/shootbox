// SPDX-License-Identifier: AGPL-3.0-only
import { I18nProvider } from "@/i18n/provider";
import { messagesFor } from "@/i18n";
import { getLocale } from "@/i18n/server";
import "@fontsource-variable/inter";
import type { Metadata } from "next";
import type { ReactNode } from "react";
import "./globals.css";

export const metadata: Metadata = {
  title: { default: "ShootBox", template: "%s · ShootBox" },
  robots: { index: false, follow: false },
};

export default async function RootLayout({ children }: { children: ReactNode }) {
  const locale = await getLocale();
  return (
    <html lang={locale} data-theme="dark">
      <body>
        <I18nProvider locale={locale} messages={messagesFor(locale)}>
          {children}
        </I18nProvider>
      </body>
    </html>
  );
}
