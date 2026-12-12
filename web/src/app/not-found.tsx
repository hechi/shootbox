// SPDX-License-Identifier: AGPL-3.0-only
import { getT } from "@/i18n/server";
import Link from "next/link";

export default async function NotFound() {
  const t = await getT();
  return (
    <main style={{ maxWidth: 480, margin: "20vh auto", padding: "0 24px", textAlign: "center" }}>
      <h1 style={{ fontSize: 24, margin: 0 }}>{t("notFound.title")}</h1>
      <p>
        <Link href="/" style={{ color: "var(--accent)" }}>
          {t("notFound.back")}
        </Link>
      </p>
    </main>
  );
}
