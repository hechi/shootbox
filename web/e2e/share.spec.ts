// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test } from "@playwright/test";
import { env, signIn } from "./login";

test("the photographer shares the gallery: link, tools, password and end date", async ({
  page,
  browser,
}) => {
  test.setTimeout(60_000);
  await signIn(page);
  await page.goto(`/shoots/${env("SHOOTBOX_E2E_GALLERY")}`);
  await page.getByRole("button", { name: "Share", exact: true }).click();
  const dialog = page.getByRole("dialog", { name: "Share gallery" });
  const url = dialog.getByLabel("Link to the gallery");
  await expect(url).toHaveValue(/\/s\/[A-Za-z0-9_-]{16,}$/);
  // the address is on this site, not the server's
  await expect(url).toHaveValue(new RegExp(`^http://127\\.0\\.0\\.1:\\d+/s/`));
  const link = await url.inputValue();

  // a client opens the link: no download yet
  const client = await browser.newPage();
  await client.goto(link);
  await client.getByLabel("Your name").fill("Poe");
  await client.getByRole("button", { name: "Open gallery" }).click();
  await client.getByRole("group", { name: /^IMG_0401\.jpg/ }).click();
  await expect(client.getByRole("heading", { level: 1 })).toHaveText(/IMG_0401\.jpg/);
  await expect(client.getByRole("link", { name: "Download" })).toHaveCount(0);

  // downloads on: the new session gets the tool (it is read when the session starts)
  const downloads = dialog.getByRole("switch", { name: "Downloads" });
  await expect(downloads).not.toBeChecked();
  await downloads.check();
  await expect(downloads).toBeChecked();
  await dialog.getByLabel("Password").fill("short");
  await dialog.getByLabel("Password").blur();
  await expect(dialog.getByRole("alert")).toHaveText("Use at least 6 characters.");
  await dialog.getByLabel("Password").fill("secret1");
  await dialog.getByLabel("Password").press("Enter");
  await expect(dialog.getByRole("button", { name: "Remove" })).toBeVisible();
  await dialog.getByLabel("Expires").fill("2999-01-30");
  await expect(dialog.getByRole("button", { name: "Never" })).toBeVisible();

  // a new visitor now needs the password, and a wrong one is refused
  const visitor = await browser.newPage();
  await visitor.goto(link);
  await visitor.getByLabel("Your name").fill("Finn");
  await visitor.getByLabel("Password").fill("wrong one");
  await visitor.getByRole("button", { name: "Open gallery" }).click();
  await expect(
    visitor.getByRole("alert").filter({ hasText: "The password is not right." }),
  ).toBeVisible();
  await visitor.getByLabel("Password").fill("secret1");
  await visitor.getByRole("button", { name: "Open gallery" }).click();
  await visitor.getByRole("group", { name: /^IMG_0401\.jpg/ }).click();
  await expect(visitor.getByRole("link", { name: "Download" })).toBeVisible();

  // the changes stay
  await dialog.getByRole("button", { name: "Done" }).click();
  await page.reload();
  await page.getByRole("button", { name: "Share", exact: true }).click();
  const again = page.getByRole("dialog", { name: "Share gallery" });
  await expect(again.getByRole("switch", { name: "Downloads" })).toBeChecked();
  await expect(again.getByLabel("Expires")).toHaveValue("2999-01-30");
  await expect(again.getByLabel("Password")).toHaveAttribute("placeholder", "••••••••");

  // the mode of the shoot
  await again.getByRole("radio", { name: /Presentation/ }).click();
  await expect(again.getByRole("radio", { name: /Presentation/ })).toHaveAttribute(
    "aria-checked",
    "true",
  );
  await again.getByRole("button", { name: "Done" }).click();
  await page.reload();
  await page.goto("/");
  await expect(page.getByRole("link", { name: /E2E Gallery/ })).toContainText("Presentation");

  // a presentation: the same link now opens the cover and the wall of photos
  await visitor.goto(link);
  await expect(visitor.getByRole("heading", { level: 1, name: "E2E Gallery" })).toBeVisible();
  await expect(visitor.getByText("Naboo Couture", { exact: true })).toBeVisible();
  await expect(visitor.getByText("3 photos")).toBeVisible();
  await expect(visitor.getByRole("link", { name: "View gallery" })).toHaveAttribute(
    "href",
    "#photos",
  );
  const wall = visitor.getByRole("main", { name: "Photos" });
  await expect(wall.getByRole("link")).toHaveCount(3);
  await expect(visitor.locator("header img").first()).toHaveJSProperty("complete", true);
  await wall.getByRole("link", { name: "IMG_0402.jpg" }).click();
  await expect(visitor.getByRole("heading", { level: 1 })).toHaveText(/IMG_0402\.jpg/);
  await client.close();
  await visitor.close();
});
