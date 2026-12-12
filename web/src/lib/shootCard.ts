// SPDX-License-Identifier: AGPL-3.0-only

/** What a shoot card needs from a shoot. */
export type CardShoot = {
  id: string;
  name: string;
  clientName?: string | null;
  mode: "collaboration" | "presentation";
  status: string;
  assetCount: number;
  stats?: {
    likes?: number;
    selected?: number;
    comments?: number;
    downloads?: number;
    uploadProgress?: number;
    passwordProtected?: boolean;
  };
  coverAssetId?: string | null;
  /** Someone is working in the shoot right now. The API has no source for this yet. */
  live?: boolean;
};

export type Badge = "draft" | "collaboration" | "presentation";

/**
 * A draft shows as Draft, whatever its mode. Else the mode says what the shoot is for. While files are still on
 * their way there is no badge: the progress is what matters then.
 */
export function badgeOf(shoot: CardShoot): Badge | null {
  if (shoot.stats?.uploadProgress !== undefined) return null;
  return shoot.status === "draft" ? "draft" : shoot.mode;
}

export type StatusLine =
  | { kind: "uploading"; percent: number }
  | { kind: "draft" }
  | { kind: "delivered"; downloads: number }
  | { kind: "password" }
  | { kind: "activity"; likes: number; selected: number; comments: number };

/**
 * The line under the client name. Files on their way come first, then the stage of the shoot. A presentation with
 * a password says so instead of the numbers of a review.
 */
export function statusLineOf(shoot: CardShoot): StatusLine {
  const stats = shoot.stats ?? {};
  if (stats.uploadProgress !== undefined) {
    return { kind: "uploading", percent: Math.round(stats.uploadProgress * 100) };
  }
  if (shoot.status === "draft") return { kind: "draft" };
  if (shoot.status === "delivered") return { kind: "delivered", downloads: stats.downloads ?? 0 };
  if (shoot.mode === "presentation" && stats.passwordProtected) return { kind: "password" };
  return {
    kind: "activity",
    likes: stats.likes ?? 0,
    selected: stats.selected ?? 0,
    comments: stats.comments ?? 0,
  };
}

/** The address of the cover picture. It leads to a fresh signed link each time. */
export function coverUrl(shoot: CardShoot): string | undefined {
  return shoot.coverAssetId ? `/v1/assets/${shoot.coverAssetId}/renditions/thumb` : undefined;
}
