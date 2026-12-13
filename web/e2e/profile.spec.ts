// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test } from "@playwright/test";
import { env, signIn } from "./login";

test("a signed-in person changes how ShootBox looks for them, and clients still see the gallery's look", async ({
  browser,
  page,
}) => {
  test.setTimeout(60_000);
  await signIn(page);
  const html = page.locator("html");
  await expect(html).toHaveAttribute("data-theme", "dark");

  // the tile of the sidebar leads to the profile, above the storage meter
  const tile = page.getByRole("link", { name: "Your profile" });
  await expect(tile).toContainText("Han Solo");
  await tile.click();
  await expect(page).toHaveURL(/\/profile$/);
  await expect(page.getByRole("heading", { name: "Profile", level: 1 })).toBeVisible();
  await expect(page.getByText("han@rebels.example")).toBeVisible();
  await expect(page.getByRole("link", { name: "Your profile" })).toHaveAttribute(
    "aria-current",
    "page",
  );
  await expect(page.getByText("Storage", { exact: true })).toBeVisible();

  try {
    // light, with an accent of their own
    await page.getByRole("radio", { name: "Light", exact: true }).check();
    await page.getByLabel("Accent color").fill("#2255aa");
    await page.getByRole("button", { name: "Save changes" }).click();
    await expect(page.getByRole("status")).toHaveText("Saved.");
    await expect(html).toHaveAttribute("data-theme", "light");
    await expect(html).toHaveCSS("--accent", "#2255AA");

    // it stays on every page and after a reload
    await page.goto("/");
    await expect(html).toHaveAttribute("data-theme", "light");
    await page.reload();
    await expect(html).toHaveAttribute("data-theme", "light");

    // the look of the organization, which clients see, is not touched
    const branding = await page.request.get("/v1/org/branding");
    expect(((await branding.json()) as { theme: string }).theme).toBe("dark");
    const client = await browser.newPage();
    await client.goto(`/s/${env("SHOOTBOX_E2E_CLIENT_LINK")}`);
    await expect(client.locator("body [data-theme]").first()).toHaveAttribute("data-theme", "dark");
    await client.close();

    // another browser session of the same person has it too, one who is not signed in does not
    const other = await browser.newPage();
    await signIn(other);
    await expect(other.locator("html")).toHaveAttribute("data-theme", "light");
    await other.close();
  } finally {
    // back to the default, so the other tests see the usual look
    await page.request.put("/v1/me/appearance", { data: { theme: "dark", accentColor: null } });
  }
  await page.goto("/profile");
  await expect(html).toHaveAttribute("data-theme", "dark");
  await expect(page.getByRole("radio", { name: "Dark", exact: true })).toBeChecked();
});
