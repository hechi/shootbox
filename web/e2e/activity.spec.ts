// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test } from "@playwright/test";
import { signIn } from "./login";

// The seed of e2e/run.sh: Han uploaded files and shared the shoots, Leia opened E2E Gallery and marked photos.
test("the photographer reads what clients did, filters it and marks it read", async ({ page }) => {
  await signIn(page);
  await page.getByRole("link", { name: /^Activity/ }).click();
  await expect(page).toHaveURL(/\/activity$/);
  await expect(page.getByRole("heading", { name: "Activity", level: 1 })).toBeVisible();
  await expect(page.getByRole("link", { name: /^Leia O\. opened E2E Gallery/ })).toBeVisible();
  await expect(
    page.getByRole("link", { name: /^Leia O\. .* in E2E Gallery/ }).first(),
  ).toBeVisible();

  await page.getByRole("link", { name: "Me", exact: true }).click();
  await expect(page).toHaveURL(/actor=me/);
  await expect(page.getByRole("link", { name: /Leia O\./ })).toHaveCount(0);
  await expect(
    page.getByRole("link", { name: /^Han S\. \(team\) uploaded/ }).first(),
  ).toBeVisible();

  await page.getByRole("link", { name: "Clients", exact: true }).click();
  await expect(page.getByRole("link", { name: /\(team\)/ })).toHaveCount(0);
  await expect(page.getByRole("link", { name: /^Leia O\. opened E2E Gallery/ })).toBeVisible();

  // the photographer's own entries are never unread; Leia's are
  await page.getByRole("link", { name: "Everyone", exact: true }).click();
  await expect(page.getByRole("img", { name: "Unread" }).first()).toBeVisible();
  await expect(page.getByLabel(/^\d+ unread$/)).toBeVisible();
  await page.getByRole("button", { name: "Mark all as read" }).click();
  await expect(page.getByRole("img", { name: "Unread" })).toHaveCount(0);
  await page.reload();
  await expect(page.getByRole("img", { name: "Unread" })).toHaveCount(0);
  await expect(page.getByLabel(/^\d+ unread$/)).toHaveCount(0);

  await page.getByRole("link", { name: /^Leia O\. opened E2E Gallery/ }).click();
  await expect(page.getByRole("heading", { name: "E2E Gallery", level: 1 })).toBeVisible();
});
