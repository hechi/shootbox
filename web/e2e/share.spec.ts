// SPDX-License-Identifier: AGPL-3.0-only
import { expect, test, type Download } from "@playwright/test";
import { readFile } from "node:fs/promises";
import { env, signIn } from "./login";

/** The names in a ZIP can be read in its file headers, so no unzip is needed to see what is in it. */
async function zipNames(download: Download): Promise<string[]> {
  const bytes = await readFile((await download.path())!);
  expect(bytes.subarray(0, 4).toString("latin1")).toBe("PK\x03\x04");
  const text = bytes.toString("latin1");
  return ["IMG_0401.jpg", "IMG_0402.jpg", "IMG_0403.jpg"].filter((n) => text.includes(n));
}

test("the photographer shares the gallery: link, tools, password and end date", async ({
  page,
  browser,
}) => {
  test.setTimeout(60_000);
  await signIn(page);
  await page.goto(`/shoots/${env("SHOOTBOX_E2E_GALLERY")}`);
  await page.getByRole("button", { name: "Share", exact: true }).click();
  // the people come first; the settings of the link are one click away
  await page
    .getByRole("dialog", { name: "Share shoot" })
    .getByRole("button", { name: "Link settings" })
    .click();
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
  // the switch moves at once; wait until the server has the change before a client joins
  const stored = page.waitForResponse(
    (r) => r.url().includes("/v1/shares/") && r.request().method() === "PATCH",
  );
  await downloads.check();
  await expect(downloads).toBeChecked();
  await stored;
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
  await page
    .getByRole("dialog", { name: "Share shoot" })
    .getByRole("button", { name: "Link settings" })
    .click();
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

  // the photographer's "Download all" gives the same ZIP
  const [mine] = await Promise.all([
    page.waitForEvent("download"),
    page.getByRole("link", { name: "Download all" }).click(),
  ]);
  expect(await zipNames(mine)).toEqual(["IMG_0401.jpg", "IMG_0402.jpg", "IMG_0403.jpg"]);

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
  // downloads are on for this link: all files come as one ZIP
  const [zip] = await Promise.all([
    visitor.waitForEvent("download"),
    visitor.getByRole("link", { name: "Download all" }).click(),
  ]);
  expect(zip.suggestedFilename()).toBe("E2E Gallery.zip");
  expect(await zipNames(zip)).toEqual(["IMG_0401.jpg", "IMG_0402.jpg", "IMG_0403.jpg"]);
  await wall.getByRole("link", { name: "IMG_0402.jpg" }).click();
  await expect(visitor.getByRole("heading", { level: 1 })).toHaveText(/IMG_0402\.jpg/);
  await client.close();
  await visitor.close();
});
