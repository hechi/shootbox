// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test } from "@playwright/test";
import { readFileSync } from "node:fs";
import path from "node:path";
import { signIn } from "./login";

const fixtures = ["IMG_0401.jpg", "IMG_0402.jpg"].map((n) =>
  path.resolve(import.meta.dirname, "../../cli/e2e/fixtures", n),
);

// Runs after the dashboard test, which counts the shoots of the seed.
test("the photographer makes a shoot with files and a password, and finds it on the dashboard", async ({
  page,
}) => {
  test.setTimeout(60_000);
  await signIn(page);
  await page.getByRole("link", { name: "+ New shoot" }).click();
  await expect(page).toHaveURL(/\/shoots\/new$/);
  await expect(page.getByRole("heading", { name: "New shoot", level: 1 })).toBeVisible();
  await expect(page.getByRole("button", { name: "Create shoot" })).toBeDisabled();

  await page.getByLabel("Shoot name").fill("E2E New Shoot");
  await page.getByLabel("Client", { exact: true }).fill("Kamino Aquatics");
  await page.getByRole("radio", { name: /Presentation/ }).check();
  await page.getByRole("switch", { name: "Protect with password" }).check();
  await page.getByLabel("Password for the link").fill("short");
  await page.getByLabel("Choose the files to upload").setInputFiles(fixtures);
  await expect(
    page.getByText("2 files ready. They are sent when the shoot is created."),
  ).toBeVisible();
  // a password under 6 characters is not accepted by the form
  await page.getByRole("button", { name: "Create shoot" }).click();
  await expect(page).toHaveURL(/\/shoots\/new$/);
  await page.getByLabel("Password for the link").fill("secret1");
  await page.getByRole("button", { name: "Create shoot" }).click();

  // the files go up and the gallery opens
  await expect(page).toHaveURL(/\/shoots\/[0-9a-f-]{36}$/, { timeout: 30_000 });
  await expect(page.getByRole("heading", { name: "E2E New Shoot", level: 1 })).toBeVisible();
  const tiles = page.getByRole("list", { name: "Files" }).locator("button[data-asset]");
  await expect(tiles).toHaveCount(2);
  await expect(tiles.nth(0)).toHaveAccessibleName(/^IMG_0401\.jpg/);

  // the dashboard shows the progress until the pictures are made, then the card as designed
  await page.goto("/");
  const card = page.getByRole("link", { name: /E2E New Shoot/ });
  await expect(card).toContainText("Kamino Aquatics · 2 files");
  await expect(async () => {
    await page.reload();
    await expect(card).toContainText("Password protected", { timeout: 1_000 });
  }).toPass({ timeout: 30_000 });
  await expect(card).toContainText("Presentation");
});

test("a file the server does not take is reported and the shoot stays open to the person", async ({
  page,
}) => {
  await signIn(page);
  await page.goto("/shoots/new");
  await page.getByLabel("Shoot name").fill("E2E Mixed");
  await page.getByLabel("Choose the files to upload").setInputFiles([
    { name: "IMG_0401.jpg", mimeType: "image/jpeg", buffer: readFileSync(fixtures[0]!) },
    { name: "notes.txt", mimeType: "text/plain", buffer: Buffer.from("not a picture") },
  ]);
  await page.getByRole("button", { name: "Create shoot" }).click();
  await expect(page.getByText(/^Not uploaded: /)).toBeVisible({ timeout: 30_000 });
  await expect(page.getByText("1 file failed")).toBeVisible();
  await page.getByRole("link", { name: "Open the shoot" }).click();
  await expect(page.getByRole("heading", { name: "E2E Mixed", level: 1 })).toBeVisible();
});
