// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test } from "@playwright/test";
import { env, signIn } from "./login";

test("the photographer picks photos from two shoots into a collection, renames it, downloads it and deletes it", async ({
  page,
}) => {
  test.setTimeout(90_000);
  const gallery = env("SHOOTBOX_E2E_GALLERY");
  const other = env("SHOOTBOX_E2E_CLIENT_ASSET");
  await signIn(page);
  const name = `E2E Portfolio ${Date.now()}`;

  // a new collection opens, empty
  await page.getByRole("link", { name: "Collections" }).click();
  await expect(page).toHaveURL(/\/collections$/);
  await page.getByRole("button", { name: "New collection" }).click();
  await page.getByLabel("Name of the collection").fill(name);
  await page.getByRole("button", { name: "Create" }).click();
  await expect(page).toHaveURL(/\/collections\/[0-9a-f-]{36}$/);
  const id = page.url().split("/").pop()!;
  await expect(page.getByRole("heading", { name, level: 1 })).toBeVisible();
  await expect(page.getByText(/This collection is empty/)).toBeVisible();
  await expect(page.getByText("No photos yet")).toBeVisible();

  // a photo of the gallery goes in with the + on its picture
  await page.goto(`/shoots/${gallery}`);
  const tile = page.locator("[data-asset]").first();
  await tile.click();
  await page.getByRole("button", { name: /^Add IMG_0401\.jpg to a collection$/ }).click();
  const menu = page.getByRole("dialog", { name: "Add to collection" });
  const row = menu.getByRole("menuitemcheckbox", { name: new RegExp(name) });
  await expect(row).toHaveAttribute("aria-checked", "false");
  const added = page.waitForResponse(
    (r) => r.request().method() === "POST" && r.url().includes("/assets") && r.ok(),
  );
  await row.click();
  await added;
  await expect(row).toHaveAttribute("aria-checked", "true");
  await page.keyboard.press("Escape");
  await expect(menu).toHaveCount(0);

  // the menu remembers, and a photo of another shoot is added through the API
  await page.reload();
  await page.locator("[data-asset]").first().click();
  await page.getByRole("button", { name: /^Add IMG_0401\.jpg to a collection$/ }).click();
  await expect(
    page
      .getByRole("dialog", { name: "Add to collection" })
      .getByRole("menuitemcheckbox", { name: new RegExp(name) }),
  ).toHaveAttribute("aria-checked", "true");
  const second = await page.request.post(`/v1/collections/${id}/assets`, {
    data: { assetIds: [other] },
  });
  expect(second.status()).toBe(200);

  // the collection has both, each with its shoot
  await page.goto(`/collections/${id}`);
  await expect(page.getByText("2 photos from 2 shoots")).toBeVisible();
  await expect(page.getByText("E2E Gallery")).toBeVisible();
  await expect(page.getByText("E2E Client")).toBeVisible();

  // the ZIP holds the proofing files
  const zip = await page.request.get(`/v1/collections/${id}/download`);
  expect(zip.status()).toBe(200);
  expect(zip.headers()["content-type"]).toBe("application/zip");
  expect((await zip.body()).subarray(0, 2).toString()).toBe("PK");

  // a photo comes out, and stays in its shoot
  const removed = page.waitForResponse((r) => r.request().method() === "DELETE" && r.ok());
  await page.getByRole("link", { name: "IMG_0401.jpg, E2E Gallery" }).hover();
  await page
    .getByRole("button", { name: "Remove IMG_0401.jpg, E2E Gallery from the collection" })
    .click();
  await removed;
  await expect(page.getByText("1 photo from 1 shoot")).toBeVisible();
  expect((await page.request.get(`/v1/shoots/${gallery}`)).status()).toBe(200);

  // rename, then delete after asking
  await page.getByRole("button", { name: "Rename" }).click();
  await page.getByLabel("Name of the collection").fill(`${name} (done)`);
  await page.getByRole("button", { name: "Save" }).click();
  await expect(page.getByRole("heading", { name: `${name} (done)`, level: 1 })).toBeVisible();
  await page.getByRole("button", { name: "Delete collection" }).click();
  await expect(page.getByText(/The photos stay in their shoots\./)).toBeVisible();
  await page.getByRole("button", { name: "Delete", exact: true }).click();
  await expect(page).toHaveURL(/\/collections$/);
  await expect(page.getByText(`${name} (done)`)).toHaveCount(0);
  expect((await page.request.get(`/v1/collections/${id}`)).status()).toBe(404);
});

test("a visitor without a session is sent to sign in", async ({ page }) => {
  await page.goto("/collections");
  await expect(page).toHaveURL(/\/login$/);
});
