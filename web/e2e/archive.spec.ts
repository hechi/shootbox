// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test } from "@playwright/test";
import { signIn } from "./login";

test("the owner archives a shoot, brings it back, archives it again and deletes it", async ({
  page,
}) => {
  test.setTimeout(60_000);
  await signIn(page);
  const name = `E2E Archive ${Date.now()}`;

  // a shoot that is archived already
  const made = await page.request.post("/v1/shoots", {
    data: { name, mode: "presentation", clientName: "Mos Eisley Eats" },
  });
  expect(made.status()).toBe(201);
  const id = ((await made.json()) as { id: string }).id;
  expect((await page.request.delete(`/v1/shoots/${id}`)).status()).toBe(204);

  await page.getByRole("link", { name: "Archive" }).click();
  await expect(page).toHaveURL(/\/archive$/);
  await expect(page.getByRole("heading", { name: "Archive", level: 1 })).toBeVisible();
  const row = page.getByRole("listitem").filter({ hasText: name });
  await expect(row).toContainText("Mos Eisley Eats  ·  0 files  ·  Archived");

  // restoring takes it out of the archive and puts it in the list, as live as its mode says
  const restored = page.waitForResponse((r) => r.request().method() === "PATCH" && r.ok());
  await row.getByRole("button", { name: /^Restore/ }).click();
  await restored;
  await expect(row).toHaveCount(0);
  const shoot = await page.request.get(`/v1/shoots/${id}`);
  expect(((await shoot.json()) as { status: string }).status).toBe("presenting");

  // the gallery has the quiet button; it asks, and a click on Cancel changes nothing
  await page.goto(`/shoots/${id}`);
  await page.getByRole("button", { name: "Archive shoot" }).click();
  await expect(
    page.getByText("Archive this shoot? Clients can no longer open its links."),
  ).toBeVisible();
  await page.getByRole("button", { name: "Cancel" }).click();
  await expect(page.getByRole("button", { name: "Archive shoot" })).toBeVisible();
  await page.getByRole("button", { name: "Archive shoot" }).click();
  await page.getByRole("button", { name: "Archive", exact: true }).click();
  await expect(page).toHaveURL(/\/archive$/);
  await expect(row).toBeVisible();

  // deleting the files asks first
  await row.getByRole("button", { name: /^Delete permanently/ }).click();
  await expect(
    page.getByText(`Delete ${name} and all its files? This cannot be undone.`),
  ).toBeVisible();
  const purged = page.waitForResponse((r) => r.request().method() === "DELETE" && r.ok());
  await page.getByRole("button", { name: "Delete files" }).click();
  await purged;
  await expect(row).toHaveCount(0);
  expect((await page.request.get(`/v1/shoots/${id}`)).status()).toBe(404);
});

test("a visitor without a session is sent to sign in", async ({ page }) => {
  await page.goto("/archive");
  await expect(page).toHaveURL(/\/login$/);
});
