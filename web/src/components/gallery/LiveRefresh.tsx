// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import { useRouter } from "next/navigation";
import { useEffect } from "react";

/** The event types of `GET /shoots/{id}/events` that change what a gallery shows. */
export const refreshingEvents = [
  "gallery.visited",
  "asset.uploaded",
  "asset.processed",
  "asset.updated",
  "asset.deleted",
  "review.changed",
  "comment.created",
  "annotation.created",
  "revision.created",
  "revision.approved",
  "revision.approval_withdrawn",
  "presence.changed",
  "selection.sent",
] as const;

/**
 * Keeps an open gallery up to date: it listens to the shoot's live events and loads the page again, at most about
 * once a second. The browser reconnects by itself and sends the last event id it saw.
 */
export function LiveRefresh({
  shootId,
  delayMs = 800,
  base = "/v1",
}: {
  shootId: string;
  delayMs?: number;
  /** `/v1` for the team, `/g/v1` for a client on a share link. */
  base?: "/v1" | "/g/v1";
}) {
  const router = useRouter();
  useEffect(() => {
    if (typeof EventSource === "undefined") return;
    const source = new EventSource(`${base}/shoots/${shootId}/events`);
    let timer: ReturnType<typeof setTimeout> | undefined;
    const refresh = () => {
      if (timer) return;
      timer = setTimeout(() => {
        timer = undefined;
        router.refresh();
      }, delayMs);
    };
    for (const type of refreshingEvents) source.addEventListener(type, refresh);
    return () => {
      if (timer) clearTimeout(timer);
      source.close();
    };
  }, [shootId, delayMs, base, router]);
  return null;
}
