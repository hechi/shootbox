// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test } from "@playwright/test";
import { env, signIn } from "./login";

test("the photographer makes an API key, uses it and revokes it", async ({ page }) => {
  await signIn(page);
  await page.getByRole("link", { name: "Settings" }).click();
  await expect(page).toHaveURL(/\/settings\/integrations$/);
  await expect(page.getByRole("heading", { name: "Integrations", level: 1 })).toBeVisible();
  // the sidebar stays, with Settings marked as the page we are on
  await expect(page.getByRole("link", { name: "Settings" })).toHaveAttribute(
    "aria-current",
    "page",
  );
  await expect(page.getByText(/shootbox login --server http:\/\/127\.0\.0\.1:\d+/)).toBeVisible();

  await page.getByRole("button", { name: "+ New key" }).click();
  await page.getByLabel("Name of the key").fill("e2e laptop");
  await page.getByRole("button", { name: "Make key" }).click();
  const secret = (await page.locator("code").first().textContent())!;
  expect(secret).toMatch(/^sbk_/);
  await expect(page.getByRole("row", { name: /e2e laptop.*read, write.*never/ })).toBeVisible();

  // the key works against the server, and then shows as used
  const shoots = await fetch(`${env("SHOOTBOX_E2E_API")}/shoots`, {
    headers: { authorization: `Bearer ${secret}` },
  });
  expect(shoots.status).toBe(200);
  await page.reload();
  await expect(page.getByText(secret)).toHaveCount(0);
  await expect(page.getByRole("row", { name: /e2e laptop.*(just now|1 min ago)/ })).toBeVisible();

  await page.getByRole("button", { name: "Revoke e2e laptop" }).click();
  await expect(page.getByRole("row", { name: /e2e laptop/ })).toHaveCount(0);
  const after = await fetch(`${env("SHOOTBOX_E2E_API")}/shoots`, {
    headers: { authorization: `Bearer ${secret}` },
  });
  expect(after.status).toBe(401);
});
