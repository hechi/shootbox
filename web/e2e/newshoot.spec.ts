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

test("a file the server does not take is reported; later files are added, renamed and removed", async ({
  page,
}) => {
  test.setTimeout(90_000);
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

  // more files go into the shoot that exists, and the grid shows them as they arrive
  const tiles = page.getByRole("list", { name: "Files" }).locator("button[data-asset]");
  await expect(tiles).toHaveCount(1);
  await page.getByLabel("Choose files to add to the shoot").setInputFiles([
    { name: "IMG_0402.jpg", mimeType: "image/jpeg", buffer: readFileSync(fixtures[1]!) },
    { name: "IMG_0403.jpg", mimeType: "image/jpeg", buffer: readFileSync(fixtures[0]!) },
  ]);
  await expect(page.getByText("Added 2 files")).toBeVisible({ timeout: 30_000 });
  await expect(tiles).toHaveCount(3, { timeout: 15_000 });

  // the Info tab renames the file and gives it a caption and a tag
  await page.getByRole("button", { name: /^IMG_0402\.jpg/ }).dblclick();
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(/IMG_0402\.jpg/);
  await page.getByRole("tab", { name: "Info" }).click();
  await page.getByLabel("File name").fill("pier");
  await page.getByLabel("Caption").fill("Golden hour on the pier.");
  await page.getByRole("button", { name: "+ Add tag" }).click();
  await page.getByLabel("New tag").fill("dock");
  await page.getByLabel("New tag").press("Enter");
  await page.getByRole("button", { name: "Save" }).click();
  await expect(page.getByText("Saved.")).toBeVisible();
  await expect(page.getByRole("heading", { level: 1 })).toHaveText(/pier\.jpg/);
  // a name another file has is refused
  await page.getByLabel("File name").fill("IMG_0401");
  await page.getByRole("button", { name: "Save" }).click();
  await expect(page.getByText("Another file in this shoot has this name.")).toBeVisible();
  await page.getByRole("link", { name: "‹ Close" }).click();

  // two files picked with Ctrl, removed for good after the question
  await expect(tiles).toHaveCount(3);
  await page.getByRole("button", { name: /^IMG_0401\.jpg/ }).click();
  await page.getByRole("button", { name: /^IMG_0403\.jpg/ }).click({ modifiers: ["Control"] });
  await expect(page.getByText("2 selected")).toBeVisible();
  await page.getByRole("button", { name: "Remove…" }).click();
  const dialog = page.getByRole("alertdialog", { name: "Remove 2 files for good?" });
  await expect(dialog).toContainText("This cannot be undone.");
  await dialog.getByRole("button", { name: "Remove 2 files" }).click();
  await expect(dialog).toBeHidden();
  await expect(tiles).toHaveCount(1);
  await page.reload();
  await expect(tiles).toHaveCount(1);
  await expect(tiles.first()).toHaveAccessibleName(/^pier\.jpg/);
});
