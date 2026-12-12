// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import { useT } from "@/i18n/provider";

export default function ErrorPage({ reset }: { error: Error; reset: () => void }) {
  const t = useT();
  return (
    <main style={{ maxWidth: 480, margin: "20vh auto", padding: "0 24px", textAlign: "center" }}>
      <h1 style={{ fontSize: 24, margin: 0 }}>{t("error.title")}</h1>
      <p style={{ color: "var(--text-4)", lineHeight: 1.4 }}>{t("error.text")}</p>
      <button
        onClick={reset}
        style={{
          height: 44,
          padding: "0 24px",
          border: 0,
          borderRadius: 22,
          background: "var(--accent)",
          color: "var(--on-accent)",
          fontWeight: 700,
          cursor: "pointer",
        }}
      >
        {t("error.retry")}
      </button>
    </main>
  );
}
