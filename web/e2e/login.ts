// SPDX-License-Identifier: AGPL-3.0-only
import { expect, type Page } from "@playwright/test";

export async function signIn(page: Page) {
  await page.goto("/login");
  await page.getByLabel("Email").fill("han@rebels.example");
  await page.getByLabel("Password").fill("a long passphrase here");
  await page.getByRole("button", { name: "Sign in" }).click();
  await expect(page.getByRole("heading", { name: "Shoots", level: 1 })).toBeVisible();
}

export function env(name: string): string {
  const value = process.env[name];
  if (!value) throw new Error(`${name} is not set: run the tests with e2e/run.sh`);
  return value;
}
