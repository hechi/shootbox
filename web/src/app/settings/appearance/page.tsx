// SPDX-License-Identifier: AGPL-3.0-only
import { apiGet } from "@/api/server";
import type { Branding } from "@/api/types";
import { Appearance } from "@/components/appearance/Appearance";
import type { Metadata } from "next";

export const metadata: Metadata = { title: "Appearance" };

export default async function AppearancePage() {
  return <Appearance branding={await apiGet<Branding>("/org/branding")} />;
}
