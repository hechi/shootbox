// SPDX-License-Identifier: AGPL-3.0-only
import { apiGet } from "@/api/server";
import { PreviewView } from "@/components/appearance/PreviewView";
import { previewOf } from "@/lib/preview";
import type { Metadata } from "next";

export const metadata: Metadata = { title: "Preview as client", robots: { index: false } };

/** Screen 28: a sample gallery in the look chosen on the Appearance page, saved or not. Only for signed-in people. */
export default async function PreviewPage({
  searchParams,
}: {
  searchParams: Promise<Record<string, string | string[] | undefined>>;
}) {
  await apiGet("/me"); // not signed in: the same redirect as every page of the team
  return <PreviewView look={previewOf(await searchParams)} />;
}
