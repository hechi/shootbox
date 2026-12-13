// SPDX-License-Identifier: AGPL-3.0-only
import type { ReviewTools, ShareLink } from "@/api/types";

export type ToolKey =
  "colorLabels" | "starsHearts" | "comments" | "annotations" | "clientUploads" | "downloads";

/** The tools of the screen, left column then right, with the tools of the API each one stands for. */
export const toolRows: { key: ToolKey; tools: (keyof ReviewTools)[] }[] = [
  { key: "colorLabels", tools: ["colorLabels"] },
  { key: "starsHearts", tools: ["stars", "likes"] },
  { key: "comments", tools: ["comments"] },
  { key: "annotations", tools: ["annotations"] },
  { key: "clientUploads", tools: ["clientUploads"] },
  { key: "downloads", tools: ["downloads"] },
];

/** Several tools of the API that one switch stands for. */
export type ToolRow = { tools: (keyof ReviewTools)[] };

/** The four switches of the people dialog (screen 17), which groups the tools more coarsely. */
export const peopleToolRows: {
  key: "starsLabels" | "heartsComments" | "annotations" | "downloads";
  tools: (keyof ReviewTools)[];
}[] = [
  { key: "starsLabels", tools: ["stars", "colorLabels"] },
  { key: "heartsComments", tools: ["likes", "comments"] },
  { key: "annotations", tools: ["annotations"] },
  { key: "downloads", tools: ["downloads"] },
];

/** A tool is on for clients when both the link and the shoot allow it. */
export function toolOn(row: ToolRow, link: ShareLink, shoot: ReviewTools): boolean {
  return row.tools.every((k) => link.permissions[k] !== false && shoot[k] !== false);
}

/** What to change to switch a tool: the link's permission, and the shoot's when the shoot has it off. */
export function toolChange(
  row: ToolRow,
  on: boolean,
  shoot: ReviewTools,
): { link: ReviewTools; shoot: ReviewTools | null } {
  const link: ReviewTools = {};
  const shootChange: ReviewTools = {};
  for (const k of row.tools) {
    link[k] = on;
    if (on && shoot[k] === false) shootChange[k] = true;
  }
  return { link, shoot: Object.keys(shootChange).length > 0 ? shootChange : null };
}

/** The link that clients get: the newest one of the role client that has not been turned off or run out. */
export function activeClientLink(
  links: ShareLink[],
  now: Date = new Date(),
): ShareLink | undefined {
  return links
    .filter(
      (l) =>
        l.role === "client" &&
        !l.revokedAt &&
        (!l.expiresAt || new Date(l.expiresAt).getTime() > now.getTime()),
    )
    .sort((a, b) => b.createdAt.localeCompare(a.createdAt))[0];
}

/** The address of the link on this site. The server names its own address; clients come in through the web app. */
export function publicUrl(link: Pick<ShareLink, "url">, origin: string): string {
  const token = link.url.split("/s/")[1]?.split(/[?#]/)[0];
  return token ? `${origin}/s/${token}` : link.url;
}

/** "2027-01-30" for a date field, from the end of a day. */
export function dateValue(iso: string | null | undefined): string {
  return iso ? iso.slice(0, 10) : "";
}

/** A day from a date field becomes the end of that day, so the link works all that day. */
export function expiryOf(day: string): string | null {
  return /^\d{4}-\d{2}-\d{2}$/.test(day) ? `${day}T23:59:59Z` : null;
}
