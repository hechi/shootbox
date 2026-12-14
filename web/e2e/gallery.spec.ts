// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test, type Page } from "@playwright/test";
import { env, signIn } from "./login";

const tiles = (page: Page) =>
  page.getByRole("list", { name: "Files" }).locator("button[data-asset]");

test("the gallery shows the files with their marks, filters and sorts them", async ({ page }) => {
  await signIn(page);
  await page.getByRole("link", { name: /E2E Gallery/ }).click();
  await expect(page.getByRole("heading", { name: "E2E Gallery", level: 1 })).toBeVisible();

  await expect(tiles(page)).toHaveCount(3);
  await expect(tiles(page).nth(0)).toHaveAccessibleName("IMG_0401.jpg, green, blue, 5 stars");
  await expect(tiles(page).nth(1)).toHaveAccessibleName("IMG_0402.jpg, 3 stars, 1 like");
  // the thumbnails load through the proxy and the signed link
  await expect
    .poll(() =>
      page
        .locator("img")
        .first()
        .evaluate((img: HTMLImageElement) => img.complete && img.naturalWidth),
    )
    .toBeGreaterThan(0);

  const filter = (name: string) => page.getByRole("link", { name, exact: true });
  await expect(filter("All files 3")).toHaveAttribute("aria-current", "true");
  await expect(filter("★  4 stars and up 1")).toBeVisible();
  await expect(filter("Color labels 1")).toBeVisible();
  await expect(filter("Flag: Yes 1")).toBeVisible();
  await expect(filter("♥  Liked 1")).toBeVisible();

  await filter("★  4 stars and up 1").click();
  await expect(page).toHaveURL(/f=stars/);
  await expect(tiles(page)).toHaveCount(1);
  await page.getByRole("link", { name: "Label green (1)" }).click();
  await expect(tiles(page)).toHaveCount(1);
  // the client gave this photo two colors, and the tile shows both
  await expect(tiles(page).nth(0)).toHaveAccessibleName(/^IMG_0401\.jpg, green, blue/);
  // a second color adds to the filter, and a file with any of them is there
  await page.getByRole("link", { name: "Label purple (0)" }).click();
  await expect(page).toHaveURL(/f=label-green%2Cpurple/);
  await expect(page.getByText("Color labels: Green or Purple")).toBeVisible();
  await expect(tiles(page)).toHaveCount(1);
  await page.getByRole("link", { name: "Label green (1)" }).click(); // green off, purple stays
  await expect(page).toHaveURL(/f=label-purple/);
  await expect(tiles(page)).toHaveCount(0);
  await page.getByRole("link", { name: "Label blue (1)" }).click();
  await expect(page).toHaveURL(/f=label-blue%2Cpurple/);
  await expect(tiles(page)).toHaveCount(1);
  await filter("♥  Liked 1").click();
  await expect(tiles(page).nth(0)).toHaveAccessibleName(/^IMG_0402.jpg/);

  await filter("All files 3").click();
  await page.getByRole("link", { name: "Likes", exact: true }).click();
  await expect(page).toHaveURL(/sort=likes/);
  await expect(tiles(page).nth(0)).toHaveAccessibleName(/^IMG_0402.jpg/);
});

test("arrow keys move the selection and the view settings stay", async ({ page }) => {
  await signIn(page);
  await page.goto(`/shoots/${env("SHOOTBOX_E2E_GALLERY")}`);
  await tiles(page).nth(0).click();
  await expect(tiles(page).nth(0)).toHaveAttribute("aria-pressed", "true");
  await page.keyboard.press("ArrowRight");
  await expect(tiles(page).nth(1)).toHaveAttribute("aria-pressed", "true");
  await expect(tiles(page).nth(1)).toBeFocused();
  await page.keyboard.press("End");
  await expect(tiles(page).nth(2)).toBeFocused();
  await page.keyboard.press("Home");
  await expect(tiles(page).nth(0)).toBeFocused();

  await expect(page.getByText("IMG_0401.jpg", { exact: true })).toBeVisible();
  await page.getByRole("switch", { name: "Show file names" }).click();
  await expect(page.getByText("IMG_0401.jpg", { exact: true })).toHaveCount(0);
  await page.reload();
  await expect(page.getByRole("switch", { name: "Show file names" })).not.toBeChecked();
  await expect(page.getByText("IMG_0401.jpg", { exact: true })).toHaveCount(0);
  await page.getByRole("switch", { name: "Show file names" }).click();
});

test("the gallery follows what a client does, live", async ({ page }) => {
  test.setTimeout(60_000);
  await signIn(page);
  await page.goto(`/shoots/${env("SHOOTBOX_E2E_GALLERY")}`);
  await expect(page.getByText(/is viewing now/)).toHaveCount(0);
  await expect(page.getByRole("region", { name: "Live activity" })).toContainText(
    "Leia O. liked IMG_0402.jpg.",
  );

  // the client opens the gallery: their stream makes them a viewer
  const guest = { "X-Share-Session": env("SHOOTBOX_E2E_GUEST") };
  const stream = new AbortController();
  const open = fetch(`${env("SHOOTBOX_E2E_API")}/shoots/${env("SHOOTBOX_E2E_GALLERY")}/events`, {
    headers: guest,
    signal: stream.signal,
  });
  const res = await open;
  expect(res.status).toBe(200);
  await expect(page.getByText("Leia O. is viewing now")).toBeVisible();

  // and likes a photo: the tile and the activity card change without a reload
  const like = await fetch(`${env("SHOOTBOX_E2E_API")}/assets/${env("SHOOTBOX_E2E_ASSET3")}/like`, {
    method: "PUT",
    headers: { ...guest, "content-type": "application/json" },
    body: JSON.stringify({ liked: true }),
  });
  expect(like.ok).toBe(true);
  await expect(tiles(page).nth(2)).toHaveAccessibleName("IMG_0403.jpg, 1 like");
  await expect(page.getByRole("region", { name: "Live activity" })).toContainText(
    // two likes in a row are told as one entry
    "Leia O. liked 2 photos.",
  );

  stream.abort();
  // the server notices a closed stream when its pings (every 10 seconds) fail, within about 20 seconds
  await expect(page.getByText("Leia O. is viewing now")).toHaveCount(0, { timeout: 30_000 });
});
