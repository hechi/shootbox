// SPDX-License-Identifier: AGPL-3.0-only
import { PreviewView } from "@/components/appearance/PreviewView";
import { previewOf } from "@/lib/preview";
import { notFound } from "next/navigation";

/** The preview of the client view (screen 28) without the sign-in, to compare it with the picture. */
export default async function DesignPreview({
  searchParams,
}: {
  searchParams: Promise<Record<string, string | string[] | undefined>>;
}) {
  if (process.env.SHOOTBOX_DESIGN_FIXTURES !== "1") notFound();
  return <PreviewView look={previewOf(await searchParams)} />;
}
