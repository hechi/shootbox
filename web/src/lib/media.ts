// SPDX-License-Identifier: AGPL-3.0-only

/**
 * `?revision=N` for the picture of a file, when its current version is known. The address then changes with each new
 * version, so the browser never shows an old picture for the new one, and the answer to it can be kept.
 */
export function revisionQuery(asset: { currentRevision?: number | null }): string {
  return asset.currentRevision ? `?revision=${asset.currentRevision}` : "";
}
