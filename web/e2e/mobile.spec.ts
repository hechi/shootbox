// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test } from "@playwright/test";
import { env } from "./login";

// A phone: 390 by 780, with touch
test.use({ viewport: { width: 390, height: 780 }, hasTouch: true, isMobile: true });

test("a client on a phone joins, sees two columns, opens a photo and the comments", async ({
  page,
}) => {
  test.setTimeout(60_000);
  await page.goto(`/s/${env("SHOOTBOX_E2E_CLIENT_LINK")}`);
  // the name page starts at the top and is as wide as the screen
  const name = page.getByLabel("Your name");
  expect((await name.boundingBox())!.width).toBeGreaterThan(300);
  await name.fill("Poe");
  await page.getByRole("button", { name: "Open gallery" }).click();

  // the shoot's name and the filters as a line of text, no studio bar
  await expect(page.getByText("E2E Client", { exact: true })).toBeVisible();
  await expect(page.getByRole("link", { name: /^All 3/ })).toBeVisible();
  await expect(page.getByRole("heading", { name: "Pick your favorites" })).toBeHidden();

  // two columns of photos
  const tiles = page.getByRole("group", { name: /^IMG_/ });
  await expect(tiles).toHaveCount(3);
  const first = (await tiles.nth(0).boundingBox())!;
  const second = (await tiles.nth(1).boundingBox())!;
  expect(second.y).toBeCloseTo(first.y, 0);
  expect(first.width).toBeLessThan(200);
  expect(second.x).toBeGreaterThan(first.x + first.width);

  // the bar says Send, and a tap on a photo opens it
  await expect(page.getByRole("button", { name: "Send selection" })).toBeVisible();
  await tiles.nth(0).tap();
  await expect(page).toHaveURL(/\/a\//);
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(
    /^1 \/ 3$|IMG_0401\.jpg\s*1 \/ 3/,
  );
  await expect(page.getByRole("link", { name: "Download" })).toBeHidden();

  // marks stay in a row under the photo, the comments are a sheet
  const photo = (await page.getByRole("img", { name: /^Photo IMG_0401/ }).boundingBox())!;
  expect(photo.width).toBeLessThanOrEqual(390);
  const labels = page.getByRole("button", { name: /^Label / });
  await expect(labels).toHaveCount(5);
  const a = (await labels.nth(0).boundingBox())!;
  const e = (await labels.nth(4).boundingBox())!;
  expect(e.y).toBeCloseTo(a.y, 0);
  expect(a.width).toBe(44);
  const field = page.getByRole("textbox", { name: "Add a comment" });
  await expect(field).toBeHidden();
  const comment = page.getByRole("button", { name: "Comment", exact: true });
  await comment.tap();
  await expect(field).toBeVisible();
  await page.getByRole("button", { name: "Close comments" }).tap();
  await expect(field).toBeHidden();

  // Draw turns the pen on
  await page.getByRole("button", { name: "Draw", exact: true }).tap();
  await expect(page.getByRole("button", { name: "Draw", exact: true })).toHaveAttribute(
    "aria-pressed",
    "true",
  );
});
