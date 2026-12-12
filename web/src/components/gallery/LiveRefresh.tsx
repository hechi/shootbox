// SPDX-License-Identifier: AGPL-3.0-only
"use client";

import { useRouter } from "next/navigation";
import { useEffect } from "react";

/** The event types of `GET /shoots/{id}/events` that change what a gallery shows. */
export const refreshingEvents = [
  "gallery.visited",
  "asset.uploaded",
  "asset.processed",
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
export function LiveRefresh({ shootId, delayMs = 800 }: { shootId: string; delayMs?: number }) {
  const router = useRouter();
  useEffect(() => {
    if (typeof EventSource === "undefined") return;
    const source = new EventSource(`/v1/shoots/${shootId}/events`);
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
  }, [shootId, delayMs, router]);
  return null;
}
