// SPDX-License-Identifier: AGPL-3.0-only
// Takes a screenshot of a page at the size of a design frame: node scripts/shot.mjs URL OUT.png [WIDTH] [HEIGHT]
import { chromium } from "@playwright/test";

const [url, out, width = "1440", height = "900"] = process.argv.slice(2);
if (!url || !out) {
  console.error("usage: node scripts/shot.mjs URL OUT.png [WIDTH] [HEIGHT]");
  process.exit(2);
}
const browser = await chromium.launch();
const page = await browser.newPage({
  viewport: { width: Number(width), height: Number(height) },
  deviceScaleFactor: 1,
});
await page.goto(url, { waitUntil: "load" });
await page.evaluate(() => document.fonts.ready);
await page.screenshot({ path: out });
await browser.close();
