// SPDX-License-Identifier: AGPL-3.0-only

const units = ["B", "kB", "MB", "GB", "TB", "PB"];

/** A size for people: 246 GB, 1.4 TB. Units of 1000, like the storage limit of the server. */
export function formatBytes(bytes: number): string {
  let value = Math.max(0, bytes);
  let unit = 0;
  while (value >= 1000 && unit < units.length - 1) {
    value /= 1000;
    unit++;
  }
  const digits = unit === 0 || value >= 10 ? 0 : 1;
  return `${value.toFixed(digits).replace(/\.0$/, "")} ${units[unit]}`;
}
