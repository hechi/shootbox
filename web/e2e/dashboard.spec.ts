// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test } from "@playwright/test";

test("a visitor without a session is sent to sign in", async ({ page }) => {
  await page.goto("/");
  await expect(page).toHaveURL(/\/login$/);
  await expect(page.getByRole("heading", { name: "Sign in" })).toBeVisible();
});

test("a wrong password shows a message and stays on the page", async ({ page }) => {
  await page.goto("/login");
  await page.getByLabel("Email").fill("han@rebels.example");
  await page.getByLabel("Password").fill("not the password");
  await page.getByRole("button", { name: "Sign in" }).click();
  await expect(page.locator("p[role=alert]")).toHaveText("Email or password is wrong.");
  await expect(page).toHaveURL(/\/login$/);
});

test("sign in, see the shoots, filter and search", async ({ page }) => {
  await page.goto("/login");
  await page.getByLabel("Email").fill("han@rebels.example");
  await page.getByLabel("Password").fill("a long passphrase here");
  await page.getByRole("button", { name: "Sign in" }).click();

  await expect(page.getByRole("heading", { name: "Shoots", level: 1 })).toBeVisible();
  await expect(page.getByRole("heading", { name: "Summer campaign" })).toBeVisible();
  await expect(page.getByRole("link", { name: "All 4" })).toHaveAttribute("aria-current", "true");
  await expect(page.getByRole("link", { name: "Collaborating 3" })).toBeVisible();
  await expect(page.getByRole("link", { name: "Presenting 1" })).toBeVisible();
  const live = page.getByRole("img", { name: "Someone is in this shoot right now" });
  await expect(live).toHaveCount(2);
  await expect(
    page.getByRole("listitem").filter({ hasText: "Summer campaign" }).locator(live),
  ).toHaveCount(1);

  await page.getByRole("link", { name: "Presenting 1" }).click();
  await expect(page).toHaveURL(/filter=presenting/);
  await expect(page.getByRole("heading", { name: "Skywalker wedding" })).toBeVisible();
  await expect(page.getByRole("heading", { name: "Summer campaign" })).toHaveCount(0);

  await page.getByRole("link", { name: "All 4" }).click();
  await expect(page).toHaveURL(/localhost|127\.0\.0\.1:\d+\/$/);
  await page.getByRole("searchbox").fill("naboo");
  await page.getByRole("searchbox").press("Enter");
  await expect(page.getByRole("heading", { name: "Autumn lookbook" })).toBeVisible();
  await expect(page.getByRole("heading", { name: "Summer campaign" })).toHaveCount(0);

  await page.getByRole("searchbox").fill("zzz");
  await page.getByRole("searchbox").press("Enter");
  await expect(page.getByText("No shoot matches.")).toBeVisible();
});
